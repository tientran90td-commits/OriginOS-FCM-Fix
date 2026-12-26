package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionState
import io.github.originosfcmguardian.autoprotection.ProtectionNotificationVisibility
import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.autostart.TargetAutostartStatus
import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.isRecoveryTargetPackage

internal fun canEnableAutomaticProtection(state: HomeUiState): Boolean =
    !state.automaticProtection.masterEnabled && !state.automaticProtection.busy &&
        !state.automaticProtection.revocationSaveFailed && state.recoveryFirmwareSupported &&
        state.targetSelectionLoadState == HomeSourceLoadState.LOADED && !state.targetSelectionStoreCorrupt &&
        state.stoppedRecovery.loaded && !state.stoppedRecovery.storageBlocked && !state.stoppedRecovery.busy && !state.detecting

/** UI availability only. Fresh package support and durable authority are checked before execution. */
internal fun canEnableTargetAutomaticProtection(state: HomeUiState, identity: SelectedTargetIdentity): Boolean =
    isRecoveryTargetPackage(identity.packageName) &&
    identity !in state.automaticProtection.configuredIdentities &&
    !state.automaticProtection.busy && !state.automaticProtection.waitingForPrivilege && !state.automaticProtection.waitingForReconciliation && !state.automaticProtection.revocationSaveFailed && state.recoveryFirmwareSupported &&
        state.shizuku.status == ShizukuStatus.READY_SHELL &&
        state.targetSelectionLoadState == HomeSourceLoadState.LOADED && !state.targetSelectionStoreCorrupt &&
        state.stoppedRecovery.loaded && !state.stoppedRecovery.storageBlocked &&
        !state.stoppedRecovery.needsReconcile && !state.stoppedRecovery.busy && !state.detecting &&
        state.selectedTargets.any { it.identity == identity &&
            it.status != TargetAutostartStatus.IDENTITY_CHANGED && it.identity !in state.targetReadInFlight }

internal fun targetAutomaticProtectionState(state: AutomaticProtectionState, identity: SelectedTargetIdentity): AutomaticProtectionState {
    val target = state.targets.firstOrNull { it.identity == identity }
        ?: return AutomaticProtectionState(detail = "Ứng dụng này chưa bật tự động bảo vệ")
    return AutomaticProtectionState(enabled = target.enabled && !state.waitingForReconciliation, busy = target.busy,
        detail = target.detail, lastCheckedAtMillis = target.lastCheckedAtMillis,
        lastOutcome = target.lastOutcome, savedAuthorization = target.savedAuthorization,
        masterEnabled = state.masterEnabled,
        waitingForPrivilege = target.waitingForPrivilege, revocationSaveFailed = state.revocationSaveFailed,
        waitingForReconciliation = state.waitingForReconciliation && target.savedAuthorization)
}

internal fun automaticProtectionStatusLabel(state: AutomaticProtectionState): String = when {
    state.waitingForReconciliation -> "Chờ kiểm tra lại"
    state.busy -> "Đang khởi động…"
    state.waitingForService -> "Đang chờ dịch vụ bảo vệ"
    state.waitingForPrivilege -> "Đang chờ Shizuku"
    state.enabled -> "Đang bảo vệ"
    state.savedAuthorization -> "Chờ kiểm tra lại"
    else -> "Chưa bật bảo vệ"
}

internal fun ProtectionNotificationVisibility.label(): String = when (this) {
    ProtectionNotificationVisibility.ALLOWED -> "Thông báo bảo vệ: được phép hiện"
    ProtectionNotificationVisibility.BLOCKED -> "Thông báo bảo vệ: hệ thống đã tắt"
    ProtectionNotificationVisibility.UNKNOWN -> "Thông báo bảo vệ: chưa rõ trạng thái"
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AutomaticProtectionCard(
    state: AutomaticProtectionState,
    canEnable: Boolean,
    hiddenFromRecents: Boolean,
    recentsMessage: String?,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onSetHidden: (Boolean) -> Unit,
    onOpenNotificationSettings: () -> Boolean = { false },
    showPreferences: Boolean = true,
    showProtectionControls: Boolean = true,
    showToggle: Boolean = true,
    targetLabel: String = "Ứng dụng",
    notificationVisibility: ProtectionNotificationVisibility = ProtectionNotificationVisibility.UNKNOWN,
    onOpenAutostartSettings: (() -> Unit)? = null,
    autostartSettingsMessage: String? = null,
) {
    var confirmHide by remember { mutableStateOf(false) }
    var notificationSettingsFailed by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(if (showProtectionControls) "$targetLabel – tự động bảo vệ" else "Cài đặt chạy nền", style = MaterialTheme.typography.titleMedium)
            if (showProtectionControls) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(automaticProtectionStatusLabel(state), modifier = Modifier.weight(1f))
                if (showToggle) AutomaticProtectionToggle(state, canEnable, onEnable, onDisable, targetLabel)
            }
            if (state.revocationSaveFailed) {
                Text("Lưu trạng thái tắt bị lỗi, hãy thử lại.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDisable, shape = MaterialTheme.shapes.small) {
                        Text("Lưu lại trạng thái tắt", textAlign = TextAlign.Center)
                    }
                }
            } else if (!state.enabled && !state.busy && !state.waitingForPrivilege &&
                !state.waitingForReconciliation && state.detail != "Chưa bật tự động bảo vệ") {
                Text(state.detail, style = MaterialTheme.typography.bodySmall)
            }
            }
            if (showPreferences) {
                Text(notificationVisibility.label(), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { notificationSettingsFailed = !onOpenNotificationSettings() },
                        shape = MaterialTheme.shapes.small) {
                        Text("Cài đặt hiện thông báo", textAlign = TextAlign.Center)
                    }
                }
                if (notificationSettingsFailed) Text("Mở bị lỗi, hãy chỉnh trong phần quản lý thông báo của hệ thống.",
                    style = MaterialTheme.typography.bodySmall)
                onOpenAutostartSettings?.let { openSettings ->
                    Text("Hãy cho Guardian và các ứng dụng cần nhận thông báo tự khởi động.", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = openSettings, shape = MaterialTheme.shapes.small) {
                            Text("Mở cài đặt tự khởi động", textAlign = TextAlign.Center)
                        }
                    }
                    autostartSettingsMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text("Ẩn khỏi đa nhiệm", modifier = Modifier.weight(1f))
                Switch(modifier = Modifier.semantics { contentDescription = "Công tắc ẩn khỏi đa nhiệm" },
                    checked = hiddenFromRecents, onCheckedChange = { if (it) confirmHide = true else onSetHidden(false) })
            }
            recentsMessage?.let { Text("Thiết lập ẩn bị lỗi, hãy thử lại.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error) }
            }
        }
    }
    if (confirmHide) AlertDialog(
        onDismissRequest = { confirmHide = false },
        title = { Text("Ẩn Guardian khỏi đa nhiệm?") },
        text = { Text("Hãy khóa ứng dụng trong đa nhiệm trước rồi mới ẩn. Sau khi ẩn, vẫn mở được Guardian từ màn hình chính.") },
        confirmButton = { TextButton(onClick = { confirmHide = false; onSetHidden(true) }) { Text("Ẩn") } },
        dismissButton = { TextButton(onClick = { confirmHide = false }) { Text("Hủy") } },
    )
}

@Composable
internal fun AutomaticProtectionToggle(state: AutomaticProtectionState, canEnable: Boolean,
    onEnable: () -> Unit, onDisable: () -> Unit, targetLabel: String = "Ứng dụng") {
    Switch(modifier = Modifier.semantics { contentDescription = "Công tắc tổng tự động bảo vệ" },
        checked = state.masterEnabled,
        enabled = automaticProtectionToggleEnabled(state, canEnable),
        onCheckedChange = { dispatchAutomaticProtectionToggle(state, canEnable, it, onEnable, onDisable) })
}

internal fun dispatchAutomaticProtectionToggle(state: AutomaticProtectionState, canEnable: Boolean,
    checked: Boolean, onEnable: () -> Unit, onDisable: () -> Unit) {
    // A rejected ON is not an OFF request, including a second click during queued startup.
    if (!checked) onDisable()
    else if (!state.masterEnabled && !state.busy && !state.revocationSaveFailed && canEnable) onEnable()
}

internal fun automaticProtectionToggleEnabled(state: AutomaticProtectionState, canEnable: Boolean): Boolean =
    state.masterEnabled || (!state.busy && !state.revocationSaveFailed && canEnable)

@Composable
internal fun AutomaticProtectionConfirmation(onConfirm: () -> Unit, onDismiss: () -> Unit, targetLabel: String = "Ứng dụng", packageName: String = "") {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Chọn $targetLabel để tự động bảo vệ?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (packageName.isNotBlank()) Text(packageName, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Cho phép Guardian tự khôi phục khả năng chạy nền khi ứng dụng này bị buộc dừng.")
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Cấp quyền và chọn") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } })
}
