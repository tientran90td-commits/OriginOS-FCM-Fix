package io.github.originosfcmguardian.ui

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.originosfcmguardian.fcmprotection.FcmMaintenanceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private fun pushProtectionCommandBusy(state: HomeUiState): Boolean =
    state.pushProtectionBusy || state.automaticProtection.busy || state.fcmProtection.busy

internal fun canStartPushProtection(state: HomeUiState): Boolean =
    !pushProtectionCommandBusy(state) && canEnableAutomaticProtection(state.copy(
        automaticProtection = state.automaticProtection.copy(masterEnabled = false))) &&
        (state.fcmProtection.configured || !state.fcmProtection.storageBlocked)

/** The unified switch represents confirmed intent; an old unfinished master alone is not FCM consent. */
internal fun pushProtectionRequested(state: HomeUiState): Boolean =
    state.pushActivation.pending ||
        state.automaticProtection.masterEnabled && (state.fcmProtection.configured || state.pushActivation.blocked)

internal fun pushProtectionToggleEnabled(state: HomeUiState): Boolean =
    pushProtectionRequested(state) || state.automaticProtection.masterEnabled || canStartPushProtection(state)

internal fun dispatchPushProtectionToggle(state: HomeUiState, checked: Boolean,
    onEnable: () -> Unit, onDisable: () -> Unit) {
    if (!checked) onDisable()
    else if (!pushProtectionRequested(state) && canStartPushProtection(state)) onEnable()
}

internal fun pushProtectionStatus(state: HomeUiState): String = when {
    state.automaticProtection.revocationSaveFailed -> "Tắt bị lỗi, hãy thử lại"
    state.pushActivation.storageFailed -> "Tạm thời không bật được"
    state.pushActivation.blocked && state.automaticProtection.masterEnabled && state.pushActivation.reason ==
        io.github.originosfcmguardian.pushactivation.PushActivationReason.UNKNOWN_RESULT -> "Hãy tắt rồi bật lại"
    state.pushActivation.blocked && state.automaticProtection.masterEnabled -> "Chờ xem kết quả bật"
    state.pushActivation.pending && !state.automaticProtection.masterEnabled -> "Đang chờ bảo vệ khởi động"
    !state.automaticProtection.masterEnabled -> "Chưa bật bảo vệ"
    state.pushProtectionBusy || state.automaticProtection.busy || state.fcmProtection.busy -> "Đang xử lý…"
    state.automaticProtection.waitingForReconciliation -> "Chờ kiểm tra lại"
    state.automaticProtection.waitingForPrivilege -> "Đang chờ Shizuku"
    state.automaticProtection.waitingForService -> "Đang chờ dịch vụ bảo vệ"
    state.fcmProtection.storageBlocked -> fcmProtectionIssueTitle(state.fcmProtection)
    state.fcmProtection.configured && (state.fcmProtection.requiresConfirmation ||
        state.fcmProtection.confirmationFailure != null) -> fcmProtectionIssueTitle(state.fcmProtection)
    !state.automaticProtection.enabled -> "Đang chờ bảo vệ chạy lại"
    !state.fcmProtection.configured -> if (state.pushActivation.pending) "Đang bật bảo vệ FCM" else "Chưa bật bảo vệ FCM"
    state.fcmProtection.maintenance == FcmMaintenanceState.WAITING_HOST -> "Đang chờ bảo vệ chạy lại"
    state.fcmProtection.maintenance == FcmMaintenanceState.ACTIVE -> "Đang bảo vệ"
    state.fcmProtection.maintenance == FcmMaintenanceState.RECONFIRM -> fcmProtectionIssueTitle(state.fcmProtection)
    state.fcmProtection.maintenance == FcmMaintenanceState.WAITING_CONNECTED -> "Đã bật, chờ kết nối FCM"
    else -> "Đang chờ bảo vệ chạy lại"
}

/** Normal progress is represented by the switch and uptime; retain actionable failures only. */
private fun pushProtectionNotice(state: HomeUiState): String? = when {
    !state.pushProtectionMessage.isNullOrBlank() -> state.pushProtectionMessage
    state.automaticProtection.revocationSaveFailed || state.pushActivation.storageFailed ||
        (state.pushActivation.blocked && state.automaticProtection.masterEnabled) -> pushProtectionStatus(state)
    state.automaticProtection.masterEnabled && (state.fcmProtection.storageBlocked ||
        state.fcmProtection.confirmationFailure != null ||
        state.fcmProtection.configured && (state.fcmProtection.requiresConfirmation ||
            state.fcmProtection.maintenance == FcmMaintenanceState.RECONFIRM)) ->
        fcmProtectionGuidance(state.fcmProtection).ifBlank { fcmProtectionIssueTitle(state.fcmProtection) }
    else -> null
}

@Composable
internal fun PushProtectionCard(state: HomeUiState, onEnable: () -> Unit, onDisable: () -> Unit,
    onReconcile: () -> Unit = {}) {
    val owner = LocalLifecycleOwner.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    // Presentation only: leaving Home or RESUMED stops the uptime ticker.
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                now = SystemClock.elapsedRealtime()
                delay(1_000)
            }
        }
    }
    val displayNow = maxOf(now, SystemClock.elapsedRealtime())
    val uptime = automaticProtectionUptimeText(state.automaticProtection, displayNow) ?: "Đã bật được --:--:--"
    val colors = MaterialTheme.colorScheme
    Card(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.24f)),
        colors = CardDefaults.cardColors(containerColor = guardianPrimaryCardColor(colors))) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Bảo vệ thông báo FCM", modifier = Modifier.weight(1f).semantics { heading() }, color = colors.primary,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Switch(checked = pushProtectionRequested(state),
                    enabled = pushProtectionToggleEnabled(state),
                    onCheckedChange = { dispatchPushProtectionToggle(state, it, onEnable, onDisable) },
                    modifier = Modifier.semantics {
                        contentDescription = "Công tắc bảo vệ thông báo FCM"
                        stateDescription = "Công tắc tổng${if (pushProtectionRequested(state)) "Đã bật" else "Đã tắt"}, ${pushProtectionStatus(state)}"
                    })
            }
            PushProtectionClockLine("Đã bật được", uptime.removePrefix("Đã bật được "))
            Text(if (state.automaticProtection.configurationAvailable)
                "Đã chọn ${state.automaticProtection.configuredIdentities.size} ứng dụng" else "Tạm thời không đọc được danh sách ứng dụng",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            val guidance = pushProtectionNotice(state)
                ?.replace("Hãy bật tự động bảo vệ và khởi động Shizuku.", "Hãy khởi động và cấp quyền Shizuku.")
            guidance?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
            if (state.stoppedRecovery.needsReconcile) {
                TextButton(onClick = onReconcile, enabled = state.stoppedRecovery.loaded &&
                    !state.stoppedRecovery.busy && !state.stoppedRecovery.storageBlocked && !state.detecting &&
                    !state.automaticProtection.enabled && !state.automaticProtection.busy && !state.pushProtectionBusy) {
                    Text("Xem kết quả lần trước")
                }
            }
        }
    }
}

@Composable
internal fun PushProtectionClockLine(label: String, value: String) {
    // Normal widths form two columns. Large fonts wrap as a pair without truncating the clock.
    FlowRow(Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString("$label $value") },
        horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurface)
    }
}
