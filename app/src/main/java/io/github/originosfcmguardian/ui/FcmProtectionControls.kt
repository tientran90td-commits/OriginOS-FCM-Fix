package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.originosfcmguardian.fcmprotection.*

internal fun fcmProtectionObservationText(state: FcmProtectionUiState, now: Long): String {
    return fcmConnectionStatus(state.latestObservation, now).text
}
internal fun fcmProtectionHeadline(state: FcmProtectionUiState) = when {
    state.storageBlocked -> "Bản ghi bất thường · đã tạm dừng"
    state.busy -> "Đang xử lý…"
    state.configured && (state.requiresConfirmation || state.maintenance == FcmMaintenanceState.RECONFIRM ||
        state.confirmationFailure != null) -> fcmProtectionIssueTitle(state)
    !state.configured -> "Chưa bật"
    state.maintenance == FcmMaintenanceState.ACTIVE -> "Đã bật"
    state.maintenance == FcmMaintenanceState.WAITING_HOST || state.maintenance == FcmMaintenanceState.STOP_PENDING -> "Đang chờ khởi động"
    else -> "Đang chờ kết nối"
}
@Composable internal fun FcmProtectionControls(state: FcmProtectionUiState, hostReady: Boolean,
    onEnable: () -> Unit, onDisable: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Bảo vệ FCM", style = MaterialTheme.typography.titleSmall)
            Text(fcmProtectionHeadline(state), style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = state.configured,
            onCheckedChange = { if (it) onEnable() else onDisable() },
            enabled = state.configured || hostReady && !state.busy && !state.storageBlocked,
            modifier = Modifier.semantics { contentDescription = "Công tắc bảo vệ FCM" })
    }
    val guidance = fcmProtectionGuidance(state)
    if (guidance.isNotEmpty()) Text(guidance, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
internal fun fcmProtectionIssueTitle(state: FcmProtectionUiState): String = when {
    state.storageBlocked || state.issue == FcmProtectionIssue.STORAGE -> "Không đọc được bản ghi bảo vệ"
    state.issue == FcmProtectionIssue.GOOGLE_IDENTITY -> "Chờ kiểm tra Dịch vụ Google Play"
    state.issue == FcmProtectionIssue.MAINTENANCE_PENDING -> "Chờ xem kết quả heartbeat lần trước"
    state.issue == FcmProtectionIssue.MAINTENANCE_BLOCKED -> "Đã tạm dừng duy trì heartbeat"
    state.issue == FcmProtectionIssue.SETUP_INCOMPLETE -> "Chưa cấp xong quyền FCM"
    state.confirmationFailure != null -> "Kiểm tra FCM không đạt"
    else -> "Quyền FCM đang chờ kiểm tra"
}

internal fun fcmProtectionGuidance(state: FcmProtectionUiState): String = when {
    state.storageBlocked -> FcmProtectionIssue.STORAGE.detail
    state.issue != null -> state.issue.detail
    state.confirmationFailure != null -> when (state.confirmationFailure) {
        FcmProtectionConfirmationFailure.HOST_UNAVAILABLE -> "Hãy bật tự động bảo vệ và khởi động Shizuku."
        FcmProtectionConfirmationFailure.BUSY,
        FcmProtectionConfirmationFailure.STOP_PENDING -> "Hãy thử lại sau."
        FcmProtectionConfirmationFailure.READ_UNAVAILABLE -> "Không đọc được trạng thái kết nối, hãy thử lại sau."
        FcmProtectionConfirmationFailure.NOT_QUALIFIED -> "Không xác nhận được trạng thái Dịch vụ Google Play, hãy thử lại sau."
        FcmProtectionConfirmationFailure.SHELL_UNAVAILABLE -> "Hãy khởi động Shizuku và cấp quyền."
        FcmProtectionConfirmationFailure.NETWORK_UNAVAILABLE -> "Hãy kiểm tra mạng rồi thử lại."
        FcmProtectionConfirmationFailure.HOST_CHANGED -> "Chưa bật xong, hãy thử lại."
    }
    state.configured && (state.requiresConfirmation || state.maintenance == FcmMaintenanceState.RECONFIRM) ->
        "Đang kiểm tra quyền FCM."
    state.maintenance == FcmMaintenanceState.WAITING_HOST -> "Hãy bật tự động bảo vệ và khởi động Shizuku."
    else -> ""
}
@Composable internal fun FcmProtectionConfirmation(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Bật bảo vệ thông báo FCM?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Tự khôi phục khả năng chạy nền cho các ứng dụng đã chọn và duy trì kết nối FCM.")
            Text("Nếu mất kết nối kéo dài, Guardian sẽ tự nối lại theo từng khoảng thời gian.")
            Text("Hãy giữ Shizuku luôn chạy và được cấp quyền.")
            Text("Có lưu nhật ký hoạt động, không đọc nội dung tin nhắn.")
        } },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Bật") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } })
}
