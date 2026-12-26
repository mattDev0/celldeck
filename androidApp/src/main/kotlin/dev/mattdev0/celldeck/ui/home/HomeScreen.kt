package dev.mattdev0.celldeck.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NetworkPing
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.mattdev0.celldeck.domain.ConnectionStatus
import dev.mattdev0.celldeck.domain.InputRules
import dev.mattdev0.celldeck.domain.WifiQrFormatter
import dev.mattdev0.celldeck.model.DashboardState
import dev.mattdev0.celldeck.model.DiagnosticState
import dev.mattdev0.celldeck.model.NetworkModes
import dev.mattdev0.celldeck.model.RouterCapabilities
import dev.mattdev0.celldeck.model.RouterMismatch
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.model.WifiState
import dev.mattdev0.celldeck.platform.generateQrImageBitmap
import dev.mattdev0.celldeck.ui.components.ConfirmDialog
import dev.mattdev0.celldeck.ui.components.DeckCard
import dev.mattdev0.celldeck.ui.components.MetricKeyValue
import dev.mattdev0.celldeck.ui.components.MobileDataConfirmDialog
import dev.mattdev0.celldeck.ui.components.NetworkModePickerSheet
import dev.mattdev0.celldeck.ui.components.PillBadge
import dev.mattdev0.celldeck.ui.components.RebootConfirmDialog
import dev.mattdev0.celldeck.ui.components.formatBytesHuman
import dev.mattdev0.celldeck.ui.components.formatMbHuman
import dev.mattdev0.celldeck.ui.components.formatMbps
import dev.mattdev0.celldeck.ui.components.formatMs
import dev.mattdev0.celldeck.ui.components.formatUptimeSeconds
import dev.mattdev0.celldeck.ui.components.rememberCopySecret
import dev.mattdev0.celldeck.ui.components.rememberExpandedSheetState
import dev.mattdev0.celldeck.ui.components.rsrpColor
import dev.mattdev0.celldeck.ui.components.sinrColor
import dev.mattdev0.celldeck.ui.theme.MonospaceOutputStyle
import dev.mattdev0.celldeck.ui.theme.TabularNumeralStyle

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    activeProfile: RouterProfile?,
    profiles: List<RouterProfile>,
    status: ConnectionStatus,
    statusMessage: String?,
    mismatch: RouterMismatch?,
    capabilities: RouterCapabilities,
    dashboard: DashboardState,
    wifiState: WifiState,
    diagnostics: DiagnosticState,
    busyAction: Boolean,
    onRefresh: () -> Unit,
    onRetryLogin: () -> Unit,
    onEditRouter: () -> Unit,
    onSelectProfile: (String) -> Unit,
    onOpenAddRouter: () -> Unit,
    onAddDetectedRouter: (RouterMismatch) -> Unit,
    onToggleMobileData: (Boolean) -> Unit,
    onSetNetworkMode: (String) -> Unit,
    onLoadWifi: () -> Unit,
    onSaveWifi: (WifiBandConfig, (Result<Unit>) -> Unit) -> Unit,
    onRunQuickPing: (String) -> Unit,
    onStopPing: () -> Unit,
    onOpenFullPingTrace: () -> Unit,
    onOpenDevices: () -> Unit,
    onOpenLocks: () -> Unit,
    onReboot: () -> Unit,
) {
    var showProfileSwitcher by remember { mutableStateOf(false) }
    var showWifiSheet by remember { mutableStateOf(false) }
    var showQuickPingSheet by remember { mutableStateOf(false) }
    var showRebootConfirm by remember { mutableStateOf(false) }
    var showMobileDataConfirm by remember { mutableStateOf(false) }
    var showNetworkModeSheet by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Top Bar: Router Switcher + Status Dot + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .clip(RoundedCornerShape(50))
                    .clickable { showProfileSwitcher = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusDotColor(status)),
                    )
                    Text(
                        text = activeProfile?.name ?: "CellDeck",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        Icons.Rounded.ExpandMore,
                        contentDescription = "Switch router",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
            }
        }

        // Mismatch Banner (guards against sending wrong router creds at shared IP)
        mismatch?.let { m ->
            DeckCard(containerColor = MaterialTheme.colorScheme.errorContainer) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "New router detected: ${m.detectedProbe.boardType}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Text(
                            text = m.reason,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val matchingExisting = profiles.firstOrNull {
                        it.model == m.detectedProbe.model && it.host == m.detectedProbe.host
                    }
                    if (matchingExisting != null) {
                        Button(onClick = { onSelectProfile(matchingExisting.id) }) {
                            Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Switch to ${matchingExisting.name}")
                        }
                    } else {
                        Button(onClick = { onAddDetectedRouter(m) }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Connect ${m.detectedProbe.boardType}")
                        }
                    }
                }
            }
        }

        // Auth / Offline Status Banner (hidden when mismatch banner is active)
        if (mismatch == null && status != ConnectionStatus.CONNECTED && statusMessage != null) {
            val loginProblem = status == ConnectionStatus.AUTH_ERROR || status == ConnectionStatus.LOCKOUT_COOLDOWN
            DeckCard(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (loginProblem) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onRetryLogin) { Text("Retry") }
                        OutlinedButton(onClick = onEditRouter) { Text("Edit password") }
                    }
                }
            }
        }

        // Connection Hero Card
        DeckCard(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillBadge(
                        text = dashboard.networkType.ifBlank { status.label },
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        icon = Icons.Rounded.SignalCellularAlt,
                    )
                    if (dashboard.operatorName.isNotBlank()) {
                        PillBadge(text = dashboard.operatorName)
                    }
                }
                val primaryRsrp = dashboard.nrRsrpDbm ?: dashboard.lteRsrpDbm
                if (primaryRsrp != null) {
                    Text(
                        text = "$primaryRsrp dBm",
                        style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                        color = rsrpColor(primaryRsrp),
                    )
                }
            }

            val bandSummary = listOfNotNull(
                dashboard.lteBands.takeIf { it.isNotBlank() },
                dashboard.nrBand.takeIf { it.isNotBlank() },
            ).joinToString(" + ")

            Text(
                text = bandSummary.ifBlank { "Waiting for radio telemetry..." },
                style = MaterialTheme.typography.headlineMedium,
            )

            val subInfo = listOfNotNull(
                dashboard.totalBandwidthLabel.takeIf { it.isNotBlank() },
                dashboard.wanIp.takeIf { it.isNotBlank() }?.let { "WAN $it" },
                dashboard.onlineDuration.takeIf { it.isNotBlank() }?.let { "Online $it" },
            ).joinToString(" · ")
            if (subInfo.isNotBlank()) {
                Text(
                    text = subInfo,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (dashboard.nrRsrpDbm != null) {
                    MetricKeyValue(
                        label = "5G RSRP",
                        value = "${dashboard.nrRsrpDbm} dBm",
                        valueColor = rsrpColor(dashboard.nrRsrpDbm),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (dashboard.nrSinrDb != null) {
                    MetricKeyValue(
                        label = "5G SINR",
                        value = "${dashboard.nrSinrDb} dB",
                        valueColor = sinrColor(dashboard.nrSinrDb),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (dashboard.lteRsrpDbm != null) {
                    MetricKeyValue(
                        label = "4G RSRP",
                        value = "${dashboard.lteRsrpDbm} dBm",
                        valueColor = rsrpColor(dashboard.lteRsrpDbm),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Live Speed & Usage Card
        DeckCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.ArrowDownward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Download",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = formatMbps(dashboard.downMbps),
                            style = MaterialTheme.typography.headlineMedium.merge(TabularNumeralStyle),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Mbps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.ArrowUpward,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Upload",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = formatMbps(dashboard.upMbps),
                            style = MaterialTheme.typography.headlineMedium.merge(TabularNumeralStyle),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Mbps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            Row(modifier = Modifier.fillMaxWidth()) {
                MetricKeyValue(
                    label = "Session RX",
                    value = formatBytesHuman(dashboard.sessionRxBytes),
                    modifier = Modifier.weight(1f),
                )
                MetricKeyValue(
                    label = "Session TX",
                    value = formatBytesHuman(dashboard.sessionTxBytes),
                    modifier = Modifier.weight(1f),
                )
                MetricKeyValue(
                    label = "Monthly",
                    value = formatMbHuman(dashboard.monthlyTotalMb),
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Quick Access Actions — 1 tap right on Home
        Text(
            text = "Quick Access",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, start = 4.dp),
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            maxItemsInEachRow = 2,
        ) {
            QuickActionTile(
                title = "Mobile Data",
                subtitle = if (dashboard.mobileDataEnabled) "Connected" else "Paused",
                icon = Icons.Rounded.CellTower,
                active = dashboard.mobileDataEnabled,
                enabled = !busyAction && status == ConnectionStatus.CONNECTED,
                modifier = Modifier.weight(1f),
                onClick = { showMobileDataConfirm = true },
            )

            QuickActionTile(
                title = "Network Mode",
                subtitle = NetworkModes.shortLabelFor(dashboard.networkModeCode).ifBlank { "Auto" },
                icon = Icons.Rounded.Tune,
                active = false,
                enabled = !busyAction && status == ConnectionStatus.CONNECTED,
                modifier = Modifier.weight(1f),
                onClick = { showNetworkModeSheet = true },
            )

            QuickActionTile(
                title = "Wi-Fi",
                subtitle = buildString {
                    if (dashboard.wifi5Enabled) append("5G")
                    if (dashboard.wifi24Enabled && dashboard.wifi5Enabled) append(" + ")
                    if (dashboard.wifi24Enabled) append("2.4G")
                    if (!dashboard.wifi24Enabled && !dashboard.wifi5Enabled) append("Off")
                },
                icon = Icons.Rounded.QrCode2,
                active = dashboard.wifi5Enabled || dashboard.wifi24Enabled,
                enabled = status == ConnectionStatus.CONNECTED,
                modifier = Modifier.weight(1f),
                onClick = {
                    onLoadWifi()
                    showWifiSheet = true
                },
            )

            QuickActionTile(
                title = "Quick Ping",
                subtitle = "Test 8.8.8.8",
                icon = Icons.Rounded.NetworkPing,
                active = false,
                enabled = status == ConnectionStatus.CONNECTED,
                modifier = Modifier.weight(1f),
                onClick = {
                    showQuickPingSheet = true
                    onRunQuickPing("8.8.8.8")
                },
            )

            QuickActionTile(
                title = "Reboot",
                subtitle = "Restart router",
                icon = Icons.Rounded.RestartAlt,
                active = false,
                enabled = !busyAction && status == ConnectionStatus.CONNECTED,
                modifier = Modifier.weight(1f),
                onClick = { showRebootConfirm = true },
            )

            if (capabilities.anyLockSupported) {
                QuickActionTile(
                    title = "Band / Cell Lock",
                    subtitle = "Lock LTE & 5G",
                    icon = Icons.Rounded.Lock,
                    active = false,
                    enabled = status == ConnectionStatus.CONNECTED,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenLocks,
                )
            }
        }

        // Compact Health Strip
        DeckCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Rounded.Thermostat,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    MetricKeyValue(
                        label = "ODU Temp",
                        value = dashboard.temperatureC?.let { "$it°C" } ?: "—",
                    )
                }

                MetricKeyValue(
                    label = "CPU",
                    value = dashboard.cpuPercent?.let { "${it.toInt()}%" } ?: "—",
                    modifier = Modifier.weight(1f),
                )

                MetricKeyValue(
                    label = "Uptime",
                    value = formatUptimeSeconds(dashboard.uptimeSeconds),
                    modifier = Modifier.weight(1f),
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenDevices),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Devices, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(
                            text = "${dashboard.connectedCount}",
                            style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                        )
                    }
                }
            }
        }
    }

    // Router Switcher Modal Sheet
    if (showProfileSwitcher) {
        ModalBottomSheet(onDismissRequest = { showProfileSwitcher = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Saved Routers", style = MaterialTheme.typography.titleLarge)
                profiles.forEach { profile ->
                    val isSelected = profile.id == activeProfile?.id
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                showProfileSwitcher = false
                                onSelectProfile(profile.id)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Router, contentDescription = null)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "${profile.model.displayName} · ${profile.host}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isSelected) {
                                Icon(Icons.Rounded.Check, contentDescription = "Active")
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = {
                        showProfileSwitcher = false
                        onOpenAddRouter()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Another Router")
                }
            }
        }
    }

    if (showWifiSheet) {
        WifiSheet(
            wifiState = wifiState,
            verifiesSave = activeProfile?.model?.commands?.wifiConfigStatus != null,
            busy = busyAction,
            onReload = onLoadWifi,
            onSave = onSaveWifi,
            onDismiss = { showWifiSheet = false },
        )
    }

    // Quick Ping Sheet
    if (showQuickPingSheet) {
        val pingSheetState = rememberExpandedSheetState()
        ModalBottomSheet(
            sheetState = pingSheetState,
            onDismissRequest = {
                onStopPing()
                showQuickPingSheet = false
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Quick Ping · ${diagnostics.targetHost}", style = MaterialTheme.typography.titleLarge)
                    if (diagnostics.running) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    }
                }

                diagnostics.summary?.let { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        s.avgMs?.let { PillBadge("Avg ${formatMs(it)}") }
                        PillBadge("${s.lossPercent}% loss")
                        PillBadge("${s.received}/${s.transmitted} rx")
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = diagnostics.errorMessage ?: diagnostics.rawOutput.ifBlank { "Starting ping..." },
                        style = MonospaceOutputStyle,
                        modifier = Modifier.padding(12.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    TextButton(
                        onClick = {
                            showQuickPingSheet = false
                            onOpenFullPingTrace()
                        },
                    ) {
                        Text("Open Full Ping & Trace")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onRunQuickPing("8.8.8.8") }) {
                            Text("Re-run")
                        }
                        Button(
                            onClick = {
                                onStopPing()
                                showQuickPingSheet = false
                            },
                        ) {
                            Text("Close")
                        }
                    }
                }
            }
        }
    }

    if (showRebootConfirm) {
        RebootConfirmDialog(
            routerName = activeProfile?.name ?: "Router",
            onConfirm = {
                showRebootConfirm = false
                onReboot()
            },
            onDismiss = { showRebootConfirm = false },
        )
    }

    if (showMobileDataConfirm) {
        MobileDataConfirmDialog(
            currentlyEnabled = dashboard.mobileDataEnabled,
            onConfirm = {
                showMobileDataConfirm = false
                onToggleMobileData(!dashboard.mobileDataEnabled)
            },
            onDismiss = { showMobileDataConfirm = false },
        )
    }

    if (showNetworkModeSheet) {
        NetworkModePickerSheet(
            model = activeProfile?.model ?: RouterModel.GENERIC_ZLT,
            currentModeCode = dashboard.networkModeCode,
            busy = busyAction,
            onSelectMode = onSetNetworkMode,
            onDismiss = { showNetworkModeSheet = false },
        )
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    active: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val container = if (active) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val content = if (active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = container,
        contentColor = content,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = content.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WifiSheet(
    wifiState: WifiState,
    verifiesSave: Boolean,
    busy: Boolean,
    onReload: () -> Unit,
    onSave: (WifiBandConfig, (Result<Unit>) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    var show5g by rememberSaveable { mutableStateOf(true) }
    var saveResult by remember { mutableStateOf<Result<Unit>?>(null) }
    var saveAttempt by remember { mutableIntStateOf(0) }
    fun clearResult() {
        saveAttempt++
        saveResult = null
    }
    val band = if (show5g) wifiState.band5 ?: wifiState.band24 else wifiState.band24 ?: wifiState.band5

    ModalBottomSheet(
        sheetState = rememberExpandedSheetState(),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Wi-Fi", style = MaterialTheme.typography.titleLarge)

            if (band == null) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val loadError = wifiState.loadError
                    if (loadError == null) {
                        CircularProgressIndicator()
                    } else {
                        Text(
                            "Couldn't load Wi-Fi settings: $loadError",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    TextButton(onClick = {
                        clearResult()
                        onReload()
                    }) { Text("Retry") }
                }
                return@Column
            }

            if (wifiState.band5 != null && wifiState.band24 != null) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = show5g,
                        onClick = {
                            if (!show5g) clearResult()
                            show5g = true
                        },
                        shape = SegmentedButtonDefaults.itemShape(0, 2),
                    ) { Text("5 GHz") }
                    SegmentedButton(
                        selected = !show5g,
                        onClick = {
                            if (show5g) clearResult()
                            show5g = false
                        },
                        shape = SegmentedButtonDefaults.itemShape(1, 2),
                    ) { Text("2.4 GHz") }
                }
            }

            WifiBandEditor(
                band = band,
                busy = busy,
                shared = verifiesSave && band.sharesNetwork,
                canChangeSharing = wifiState.canChangeSharing(band),
                canSwitchRadio = wifiState.canSwitchRadio(band),
                bothBandsOn = wifiState.bothBandsOn,
                saveResult = saveResult?.takeIf { verifiesSave || it.isFailure },
                onEdit = ::clearResult,
            ) { config ->
                clearResult()
                val attempt = saveAttempt
                onSave(config) { if (attempt == saveAttempt) saveResult = it }
            }
        }
    }
}

@Composable
private fun WifiBandEditor(
    band: WifiBandConfig,
    busy: Boolean,
    shared: Boolean,
    canChangeSharing: Boolean,
    canSwitchRadio: Boolean,
    bothBandsOn: Boolean,
    saveResult: Result<Unit>?,
    onEdit: () -> Unit,
    onSave: (WifiBandConfig) -> Unit,
) {
    val bandLabel = if (band.is5GHz) "5 GHz" else "2.4 GHz"
    val copySecret = rememberCopySecret("Wi-Fi password")
    var radioOn by remember(band) { mutableStateOf(band.enabled) }
    var ssid by remember(band) { mutableStateOf(band.ssid) }
    val passwordState = remember(band) { TextFieldState(band.password) }
    var broadcast by remember(band) { mutableStateOf(band.broadcastSsid) }
    var sharing by remember(band) { mutableStateOf(band.sharesNetwork) }
    var showPassword by remember { mutableStateOf(false) }
    var confirmSave by remember { mutableStateOf(false) }

    val edited = band.copy(
        enabled = radioOn,
        ssid = if (ssid == band.ssid) ssid else ssid.trim(),
        password = passwordState.text.toString(),
        broadcastSsid = broadcast,
        wifiSames = if (sharing == band.sharesNetwork) band.wifiSames else if (sharing) "1" else "0",
    )
    val ssidError = InputRules.ssidError(edited.ssid)
    val passwordError = InputRules.wifiPasswordError(edited.authType, edited.password)
    val changed = edited != band
    LaunchedEffect(edited) {
        if (changed && !busy) onEdit()
    }

    DeckCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("$bandLabel network", style = MaterialTheme.typography.titleMedium)
                if (!canSwitchRadio) {
                    Text(
                        "Locked while both bands share one network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(checked = radioOn, onCheckedChange = { radioOn = it }, enabled = !busy && canSwitchRadio)
        }
        OutlinedTextField(
            value = ssid,
            onValueChange = { ssid = it },
            enabled = !busy,
            label = { Text("Network name") },
            singleLine = true,
            isError = ssidError != null,
            supportingText = ssidError?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedSecureTextField(
            state = passwordState,
            enabled = !busy,
            label = { Text("Password") },
            textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
            isError = passwordError != null,
            supportingText = passwordError?.let { { Text(it) } },
            trailingIcon = {
                IconButton(onClick = { showPassword = !showPassword }) {
                    Icon(
                        if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showPassword) "Hide password" else "Show password",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Broadcast network name", style = MaterialTheme.typography.bodyMedium)
            Switch(checked = broadcast, onCheckedChange = { broadcast = it }, enabled = !busy)
        }
        if (canChangeSharing) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Same network for both bands", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        when {
                            band.sharesNetwork -> "Turn this off and save to switch 2.4 GHz or 5 GHz on or off."
                            bothBandsOn -> "Devices choose between 2.4 GHz and 5 GHz by themselves."
                            else -> "Turn on both bands to use this."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = sharing,
                    onCheckedChange = { sharing = it },
                    enabled = !busy && (band.sharesNetwork || bothBandsOn),
                )
            }
        }
        Button(
            onClick = { confirmSave = true },
            enabled = changed && ssidError == null && passwordError == null && !busy,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save changes")
        }
        saveResult?.let {
            Text(
                text = it.fold({ "Wi-Fi settings confirmed" }, { error -> error.message ?: "Could not verify Wi-Fi settings" }),
                style = MaterialTheme.typography.bodySmall,
                color = if (it.isFailure) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // The QR always reflects what is saved on the router, so it never shares an unsaved password.
    if (band.enabled) {
        val qrBitmap = remember(band) { generateQrImageBitmap(WifiQrFormatter.format(band), sizePx = 420) }
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Scan to join", style = MaterialTheme.typography.labelMedium)
                if (qrBitmap != null) {
                    Surface(shape = RoundedCornerShape(12.dp), color = Color.White) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "QR code to join ${band.ssid}",
                            modifier = Modifier.size(180.dp).padding(10.dp),
                        )
                    }
                }
                Text(band.ssid, style = MaterialTheme.typography.titleMedium)
                if (band.password.isNotBlank()) {
                    OutlinedButton(onClick = { copySecret(band.password) }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Copy password")
                    }
                }
            }
        }
    }

    if (confirmSave) {
        val turningOff = band.enabled && !edited.enabled
        val credentialsChanged = edited.ssid != band.ssid || edited.password != band.password
        val sharingChanged = edited.sharesNetwork != band.sharesNetwork
        ConfirmDialog(
            title = if (turningOff) "Turn off $bandLabel Wi-Fi?" else "Apply Wi-Fi changes?",
            message = when {
                sharingChanged && edited.sharesNetwork ->
                    "Both bands will use this network's name and password. Wi-Fi restarts, and devices on the other band must rejoin."
                sharingChanged ->
                    "2.4 GHz and 5 GHz become separate networks. Wi-Fi restarts, and some devices may need to rejoin."
                turningOff && shared && credentialsChanged ->
                    "This turns off $bandLabel Wi-Fi and disconnects its devices, possibly including this phone. Devices on the other band must rejoin with the new name or password."
                turningOff && shared && broadcast != band.broadcastSsid ->
                    "This turns off $bandLabel Wi-Fi and disconnects its devices, possibly including this phone. Name broadcasting also changes on the other band."
                turningOff -> "Devices on the $bandLabel network, possibly including this phone, will disconnect."
                shared && credentialsChanged -> "This changes the shared network on both bands. Devices must rejoin with the new name or password."
                shared && broadcast != band.broadcastSsid -> "This changes name broadcasting on both bands."
                credentialsChanged -> "The $bandLabel network restarts. Devices must rejoin with the new name or password."
                else -> "The $bandLabel network restarts and connected devices drop for a few seconds."
            },
            confirmLabel = if (turningOff) "Turn off" else "Apply",
            destructive = turningOff,
            onConfirm = {
                confirmSave = false
                onSave(edited)
            },
            onDismiss = { confirmSave = false },
        )
    }
}

private fun statusDotColor(status: ConnectionStatus): Color = when (status) {
    ConnectionStatus.CONNECTED -> Color(0xFF22C55E)
    ConnectionStatus.CONNECTING -> Color(0xFFF59E0B)
    ConnectionStatus.NEEDS_SETUP -> Color(0xFF94A3B8)
    ConnectionStatus.AUTH_ERROR,
    ConnectionStatus.LOCKOUT_COOLDOWN,
    ConnectionStatus.MISMATCH_BLOCKED,
    ConnectionStatus.OFFLINE,
    -> Color(0xFFEF4444)
}
