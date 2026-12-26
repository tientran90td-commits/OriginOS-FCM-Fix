package io.github.originosfcmguardian.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.material3.FilterChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.github.originosfcmguardian.BuildConfig
import io.github.originosfcmguardian.R
import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.autostart.TargetAutostartStatus
import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.SelectedTargetUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onShizukuAction: () -> Unit,
    onOpenAutostartSettings: () -> Unit,
    onShowTargetSelection: () -> Unit,
    onDismissTargetSelection: () -> Unit,
    onSetTargetSelected: (String, Boolean) -> Unit,
    onCheckTarget: (String) -> Unit,
    onClearCorruptTargetSelection: () -> Unit,
    onExportCombinedDiagnosticReport: () -> Unit = {},
    onRequestStoppedRecovery: (SelectedTargetIdentity) -> Unit = {},
    onConfirmStoppedRecovery: () -> Unit = {},
    onDismissStoppedRecovery: () -> Unit = {},
    onReconcileStoppedRecovery: () -> Unit = {},
    onRequestAutomaticProtection: () -> Unit = {},
    onConfirmAutomaticProtection: () -> Unit = {},
    onDismissAutomaticProtection: () -> Unit = {},
    onStopAutomaticProtection: () -> Unit = {},
    onRequestTargetAutomaticProtection: (SelectedTargetIdentity) -> Unit = { onRequestAutomaticProtection() },
    onStopTargetAutomaticProtection: (SelectedTargetIdentity) -> Unit = { onStopAutomaticProtection() },
    onRequestAppAutomaticProtection: (String) -> Unit = {},
    onRefreshApps: () -> Unit = {},
    onSetHiddenFromRecents: (Boolean) -> Unit = {},
    onOpenProtectionNotificationSettings: () -> Boolean = { false },
    onRefreshShizuku: () -> Unit = {},
    onOpenShizuku: () -> Unit = {},
    onOpenFcmDiagnostics: () -> Boolean = { false },
    onRequestFcmProtection: () -> Unit = {},
    onConfirmFcmProtection: () -> Unit = {},
    onDismissFcmProtection: () -> Unit = {},
    onDisableFcmProtection: () -> Unit = {},
    onRequestAddGuardianTile: ((String) -> Unit) -> Unit = { result ->
        result("Kéo Trung tâm điều khiển xuống, vào chỉnh sửa, rồi kéo ô “Bảo vệ thông báo” vào khu vực hay dùng.")
    },
    onCheckVisibleApp: (SelectedTargetIdentity) -> Unit = { onCheckTarget(it.packageName) },
    onRecheckSelectedApps: () -> Unit = {},
    onShowSystemAppsChanged: (Boolean) -> Unit = {},
) {
    var primaryTab by rememberSaveable { mutableStateOf("home") }
    var secondaryDestination by rememberSaveable { mutableStateOf<String?>(null) }
    var fcmDiagnosticsUnavailable by rememberSaveable { mutableStateOf(false) }
    var appSearch by rememberSaveable { mutableStateOf("") }
    val destination = secondaryDestination ?: primaryTab
    val homeScroll = rememberScrollState()
    val settingsScroll = rememberScrollState()
    BackHandler(enabled = secondaryDestination != null || primaryTab != "home") {
        if (secondaryDestination != null) secondaryDestination = null else primaryTab = "home"
    }
    if (state.fcmProtectionConfirmation) FcmProtectionConfirmation(onConfirmFcmProtection, onDismissFcmProtection)
    var showNoTouchProtection by remember { mutableStateOf(false) }
    if (showNoTouchProtection) {
        NoTouchProtectionDialog(onDismiss = { showNoTouchProtection = false },
            onRequestAddTile = onRequestAddGuardianTile)
    }
    fun eligible(target: io.github.originosfcmguardian.autostart.SelectedTargetUiState) =
        !state.automaticProtection.enabled && !state.automaticProtection.busy && canOfferStoppedRecovery(target, state.stoppedRecovery,
            state.targetSelectionLoadState == HomeSourceLoadState.LOADED && !state.targetSelectionStoreCorrupt,
            state.recoveryFirmwareSupported, state.shizuku.status == ShizukuStatus.READY_SHELL,
            state.detecting || target.identity in state.targetReadInFlight)
    if (recoveryConfirmationStillValid(state.stoppedRecovery.confirmationIdentity, state.selectedTargets, ::eligible)) {
        val target = state.selectedTargets.first { it.identity == state.stoppedRecovery.confirmationIdentity }
        StoppedRecoveryConfirmation(onConfirmStoppedRecovery, onDismissStoppedRecovery, target.label, target.identity.packageName)
    }
    val confirmingApp = state.visibleApps.firstOrNull { it.identity == state.automaticConfirmationIdentity }
    if (state.automaticConfirmationIdentity != null && confirmingApp != null && appProtectionPrerequisites(state, confirmingApp)) {
        AutomaticProtectionConfirmation(onConfirmAutomaticProtection, onDismissAutomaticProtection,
            confirmingApp.label,
            state.automaticConfirmationIdentity.packageName)
    }
    Scaffold(
        topBar = { TopAppBar(
            title = {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (destination == "home") Surface(
                        shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(36.dp)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_guardian_tile), contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column {
                        Text(when (destination) {
                            "apps" -> "Ứng dụng"
                            "settings" -> "Cài đặt"
                            else -> "Guardian"
                        }, modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (destination == "home") Text("Quản lý chạy nền OriginOS",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            },
            navigationIcon = {
                if (secondaryDestination != null) TextButton(onClick = {
                    secondaryDestination = null
                }) { Text("Quay lại") }
            },
            actions = {
                if (secondaryDestination == null) TextButton(onClick = {
                    fcmDiagnosticsUnavailable = !onOpenFcmDiagnostics()
                }) { Text("FCM Diagnostics", style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
        )
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp) {
                    NavigationBarItem(selected = primaryTab == "home" && secondaryDestination == null,
                        onClick = { primaryTab = "home"; secondaryDestination = null },
                        icon = { NavigationGlyph(home = true) }, label = { Text("Trang chủ") },
                        modifier = Modifier.semantics { contentDescription = "Thẻ Trang chủ" })
                    NavigationBarItem(selected = primaryTab == "apps" && secondaryDestination == null,
                        onClick = { primaryTab = "apps"; secondaryDestination = null },
                        icon = { NavigationGlyph(home = false) }, label = { Text("Ứng dụng") },
                        modifier = Modifier.semantics { contentDescription = "Thẻ Ứng dụng" })
                }
            }
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .guardianDestinationEnter(destination)
                .then(if (destination == "apps") Modifier else Modifier.verticalScroll(when (destination) {
                    "settings" -> settingsScroll
                    else -> homeScroll
                }))
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (fcmDiagnosticsUnavailable && secondaryDestination == null) Text(
                io.github.originosfcmguardian.fcm.GMS_DIAGNOSTICS_UNAVAILABLE,
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            if (destination == "home") {
                HomeOverview(state,
                    { secondaryDestination = "settings" }, onShizukuAction = onShizukuAction,
                    onEnableMaster = onRequestAutomaticProtection, onDisableMaster = onStopAutomaticProtection,
                    onReconcile = onReconcileStoppedRecovery)
            }

            if (destination == "settings") {
            StatusCard("Chế độ hoạt động") {
                ShizukuWorkModeContent(state.shizuku, onShizukuAction, onRefreshShizuku,
                    onOpenShizuku, onNoTouch = { showNoTouchProtection = true })
            }

            AutomaticProtectionCard(state.automaticProtection, canEnableAutomaticProtection(state),
                state.hiddenFromRecents, state.recentsMessage, onRequestAutomaticProtection,
                onStopAutomaticProtection, onSetHiddenFromRecents, onOpenProtectionNotificationSettings,
                showProtectionControls = false, notificationVisibility = state.protectionNotificationVisibility,
                onOpenAutostartSettings = onOpenAutostartSettings,
                autostartSettingsMessage = state.autostartSettingsMessage)
            DiagnosticExportEntry(state, onExportCombinedDiagnosticReport)
            }

            if (destination == "apps") {
            AppsProtectionList(state, appSearch, { appSearch = it }, onRefreshApps,
                onRequestAppAutomaticProtection, onStopTargetAutomaticProtection, onClearCorruptTargetSelection,
                onRecheckSelected = onRecheckSelectedApps,
                onShowSystemAppsChanged = onShowSystemAppsChanged,
                modifier = Modifier.weight(1f), details = { row ->
                    val target = protectionAppRecheckTarget(state, row)
                    AppRecheckDetails(target,
                        checking = row.currentInstallation && row.app.identity in state.targetReadInFlight,
                        blocked = !canRecheckProtectionApp(state, row),
                        onCheck = {
                            if (canRecheckProtectionApp(state, row)) row.app.identity?.let(onCheckVisibleApp)
                        })
                }
            )
            }

        }
    }

    if (state.targetSelection.visible) {
        var selectionSearch by rememberSaveable { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismissTargetSelection,
            title = { Text("Chọn ứng dụng cần theo dõi") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    OutlinedTextField(value = selectionSearch, onValueChange = { selectionSearch = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Tìm ứng dụng") })
                    if (state.targetSelection.loading) Text("Đang đọc các ứng dụng mở được…")
                    val candidates = state.targetSelection.candidates.filter {
                        it.label.contains(selectionSearch.trim(), ignoreCase = true) ||
                            it.packageName.contains(selectionSearch.trim(), ignoreCase = true)
                    }
                    if (!state.targetSelection.loading && candidates.isEmpty()) Text("Không tìm thấy ứng dụng")
                    candidates.forEach { candidate ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Checkbox(
                                checked = candidate.selected,
                                onCheckedChange = { checked ->
                                    onSetTargetSelected(candidate.packageName, checked)
                                },
                            )
                            Column(modifier = Modifier.weight(1f).padding(top = 10.dp)) {
                                Text(candidate.label)
                            }
                        }
                    }
                    state.targetSelection.message?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissTargetSelection) { Text("Xong") }
            },
        )
    }
}

@Composable
internal fun NoTouchProtectionDialog(onDismiss: () -> Unit,
    onRequestAddTile: ((String) -> Unit) -> Unit) {
    var additionPending by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tự giữ bảo vệ") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Thêm ô “Bảo vệ thông báo” vào Trung tâm điều khiển; mỗi lần kéo xuống, ô này có thể bật lại bảo vệ nếu bị ngắt bất ngờ.")
                Text("Hãy giữ Shizuku và Bảo vệ thông báo FCM luôn bật. Nếu bạn tự tắt bảo vệ, ứng dụng sẽ không tự bật lại.")
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            Button(enabled = !additionPending, shape = MaterialTheme.shapes.small, onClick = {
                additionPending = true
                onRequestAddTile { additionPending = false; message = it }
            }) { Text(if (additionPending) "Chờ hệ thống xác nhận…" else "Thêm ô") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Đóng") } },
    )
}

@Composable
internal fun SelectedTargetDetails(
    target: SelectedTargetUiState,
    checking: Boolean,
    recovery: StoppedRecoveryUiState,
    recoveryEligible: Boolean,
    detectionBusy: Boolean = false,
    onCheck: () -> Unit,
    onSettings: () -> Unit,
    onRemove: () -> Unit,
    onRequestRecovery: () -> Unit,
    onReconcile: () -> Unit,
    automaticControls: (@Composable () -> Unit)? = null,
    automaticToggle: (@Composable () -> Unit)? = null,
    automaticStatus: String? = null,
    initiallyExpanded: Boolean = true,
    confirmedCounts: String? = null,
    showHeader: Boolean = true,
) {
    var expanded by rememberSaveable(target.identity.packageName, target.identity.firstInstallTime) { mutableStateOf(initiallyExpanded) }
    val recovering = recovery.phase == StoppedRecoveryPhase.RECOVERING && recovery.activeIdentity == target.identity
    val wake = targetWakePresentation(target, checking)
    Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showHeader) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TargetAppIcon(target)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(target.label, fontWeight = FontWeight.SemiBold)
                automaticStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (automaticControls == null) Text("Chỉ kiểm tra và hướng dẫn cài đặt", style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(wake.tone.color(), CircleShape))
                    Text(wake.text, color = wake.tone.color(), style = MaterialTheme.typography.bodySmall)
                }
            }
            automaticToggle?.invoke()
            TextButton(onClick = { expanded = !expanded },
                modifier = Modifier.semantics { contentDescription = "${target.label}Chi tiết" }) {
                Text(if (expanded) "Thu gọn" else "Chi tiết")
            }
        }
        }
    if (!showHeader || expanded) {
    if (!showHeader) Text(wake.text, color = wake.tone.color(), style = MaterialTheme.typography.bodySmall)
    Text(target.identity.packageName, style = MaterialTheme.typography.bodySmall)
    confirmedCounts?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (automaticControls == null) Text("Ứng dụng này hiện chỉ hỗ trợ kiểm tra và hướng dẫn cài đặt.", style = MaterialTheme.typography.bodySmall)
    automaticControls?.invoke()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onCheck, enabled = !checking && !recovering && !detectionBusy) {
            Text(if (checking) "Đang kiểm tra…" else "kiểm tra lại")
        }
        OutlinedButton(onClick = onSettings) { Text("Cài đặt hệ thống") }
        TextButton(onClick = onRemove) { Text("Bỏ") }
    }
    StoppedRecoveryAction(stoppedRecoveryActionPresentation(target, recovery, recoveryEligible), onRequestRecovery)
    if (recovery.recordIdentity == target.identity) {
        StoppedRecoveryReceipt(recovery, target, reconcileBusy = checking || detectionBusy, onReconcile = onReconcile)
    }
    }
    }
    }
}

@Composable
private fun HomeOverview(state: HomeUiState,
    onSettings: () -> Unit, onShizukuAction: () -> Unit,
    onEnableMaster: () -> Unit, onDisableMaster: () -> Unit,
    onReconcile: () -> Unit) {
    ShizukuHomeCard(state.shizuku, onSettings, onShizukuAction)
    PushProtectionCard(state, onEnableMaster, onDisableMaster, onReconcile)
    RecoveryCountsCard(state)
    StatusCard("Giới thiệu") {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 280.dp || LocalDensity.current.fontScale > 1.3f) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AboutVersion()
                    AppUpdateControls()
                }
            } else {
                val actionWidth = maxWidth * 0.55f
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) { AboutVersion() }
                    Box(Modifier.widthIn(max = actionWidth)) { AppUpdateControls() }
                }
            }
        }
    }
}

@Composable
private fun AboutVersion() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("OriginOS FCM Guardian", style = MaterialTheme.typography.bodyMedium)
        Text(BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DiagnosticExportEntry(state: HomeUiState, onExport: () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DiagnosticReportExportButton(state.diagnosticReportExportBusy, modifier = Modifier.fillMaxWidth(), onExport = onExport)
        state.diagnosticReportExportFeedback?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun ShizukuHomeCard(state: io.github.originosfcmguardian.privileged.ShizukuStatusSnapshot,
    onSettings: () -> Unit, onAction: () -> Unit) {
    val presentation = shizukuWorkModePresentation(state)
    val colors = MaterialTheme.colorScheme
    val ready = state.status == ShizukuStatus.READY_SHELL
    Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Shizuku", modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(presentation.statusLabel, style = MaterialTheme.typography.bodySmall,
                        color = if (state.status == ShizukuStatus.ERROR || state.status == ShizukuStatus.READY_ROOT)
                            colors.error else colors.onSurfaceVariant)
                }
                OutlinedButton(onClick = onSettings, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.semantics { contentDescription = "Cài đặt kết nối và chạy nền" },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    Text("Cài đặt", style = MaterialTheme.typography.labelMedium)
                }
            }
            if (!ready) {
                Text(when (state.status) {
                    ShizukuStatus.PERMISSION_REQUIRED -> if (state.authorizationBlocked)
                        "Hãy cho phép Guardian trong Shizuku." else "Hãy cấp quyền cho Guardian dùng Shizuku."
                    else -> presentation.summary
                }, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                presentation.actionLabel?.let { label -> Button(onClick = onAction) { Text(label) } }
            }
        }
    }
}

@Composable
private fun RecoveryCountsCard(state: HomeUiState) {
    StatusCard("Gỡ trạng thái buộc dừng") {
        val counts = state.recoveryCounts
        if (counts.available) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(counts.byIdentity.values.sumOf { it.today }.toString(), style = MaterialTheme.typography.headlineMedium)
                    Text("Hôm nay", style = MaterialTheme.typography.labelMedium)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(counts.byIdentity.values.sumOf { it.week }.toString(), style = MaterialTheme.typography.headlineMedium)
                    Text("Tuần này", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (!counts.available) Text("Tạm thời chưa có số liệu", style = MaterialTheme.typography.bodySmall)
        else Text(recoveryCountsSnapshotText(counts.calculatedAtMillis, counts.zoneId),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NavigationGlyph(home: Boolean) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        val stroke = Stroke(width = 1.8.dp.toPx())
        if (home) {
            drawPath(Path().apply {
                moveTo(3 * unit, 11 * unit); lineTo(12 * unit, 3 * unit); lineTo(21 * unit, 11 * unit)
                moveTo(6 * unit, 9 * unit); lineTo(6 * unit, 21 * unit); lineTo(18 * unit, 21 * unit); lineTo(18 * unit, 9 * unit)
                moveTo(10 * unit, 21 * unit); lineTo(10 * unit, 15 * unit); lineTo(14 * unit, 15 * unit); lineTo(14 * unit, 21 * unit)
            }, color, style = stroke)
        } else {
            listOf(4f to 4f, 14f to 4f, 4f to 14f, 14f to 14f).forEach { (x, y) ->
                drawRect(color, Offset(x * unit, y * unit), Size(6 * unit, 6 * unit), style = stroke)
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, attention: Boolean = false, emphasis: Boolean = false,
    content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    // Accent marks the primary controls, not connection health or runnable authority.
    Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, if (attention) colors.error.copy(alpha = 0.3f)
            else if (emphasis) colors.primary.copy(alpha = 0.24f) else colors.outlineVariant.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(containerColor = if (attention) MaterialTheme.colorScheme.errorContainer
            else if (emphasis) lerp(colors.surfaceContainer, colors.primaryContainer, 0.24f)
            else MaterialTheme.colorScheme.surfaceContainer,
            contentColor = if (attention) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface)) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = if (attention) colors.onErrorContainer else if (emphasis) colors.primary else colors.onSurface)
            content()
        }
    }
}

private fun ShizukuStatus.label(): String = when (this) {
    ShizukuStatus.NOT_INSTALLED -> "Chưa cài"
    ShizukuStatus.NOT_RUNNING -> "Chưa khởi động"
    ShizukuStatus.PERMISSION_REQUIRED -> "Chờ cấp quyền"
    ShizukuStatus.READY_SHELL -> "Đã cấp quyền · shell sẵn sàng"
    ShizukuStatus.READY_ROOT -> "Chế độ Root (không hỗ trợ)"
    ShizukuStatus.ERROR -> "Lỗi"
}

private fun TargetAutostartStatus.label(): String = when (this) {
    TargetAutostartStatus.NOT_CHECKED -> "Chưa kiểm tra"
    TargetAutostartStatus.CHECKING -> "Đang kiểm tra"
    TargetAutostartStatus.ALLOWED -> "Đã cho phép"
    TargetAutostartStatus.NEEDS_USER_ACTION -> "Chưa cho phép"
    TargetAutostartStatus.UNKNOWN -> "chưa rõ"
    TargetAutostartStatus.IDENTITY_CHANGED -> "Nhận dạng ứng dụng đã thay đổi"
    TargetAutostartStatus.UNAVAILABLE -> "Tạm thời không đọc được"
}

internal fun formatRecordTime(epochMillis: Long): String =
    java.text.DateFormat.getDateTimeInstance(
        java.text.DateFormat.MEDIUM,
        java.text.DateFormat.SHORT,
    ).format(java.util.Date(epochMillis))
