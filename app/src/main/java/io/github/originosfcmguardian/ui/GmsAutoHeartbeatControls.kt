package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.originosfcmguardian.gmsheartbeat.GmsAutoHeartbeatUiState

internal fun gmsAutoHeartbeatHeadline(state: GmsAutoHeartbeatUiState): String = when {
    state.busy || state.stopPending -> "Đang kiểm tra phiên heartbeat"
    state.active -> "Đã bật phiên · tối thiểu 15 phút"
    state.configured && state.resumeAuthorized && !state.requiresConfirmation -> "Đã tạm dừng heartbeat · chờ dịch vụ chạy lại"
    state.configured -> "Đã lưu lựa chọn · heartbeat đang tạm dừng"
    else -> "Chưa bật heartbeat định kỳ"
}

internal fun gmsAutoHeartbeatScopeText(state: GmsAutoHeartbeatUiState): String = when (state.consentVersion) {
    3 -> "Sau khi dịch vụ, ứng dụng hoặc máy khởi động lại, chỉ nối lại khi phần bảo vệ và Shizuku sẵn sàng và đạt kiểm tra an toàn; mỗi lần chờ lại ít nhất 15 phút."
    2 -> "Quyền cũ chỉ cho nối lại trong cùng một lần mở máy; sau khi khởi động lại máy cần xác nhận lại, quyền cũ không tự nâng cấp."
    1 -> "Quyền cũ không cho tự nối lại sau khi ứng dụng hoặc máy khởi động lại; cần xác nhận lại."
    else -> "Xác nhận mới cho phép nối lại sau khi khởi động lại máy; cần phần bảo vệ và Shizuku sẵn sàng. Có thể trễ khi máy ngủ."
}

@Composable
internal fun GmsAutoHeartbeatControls(state: GmsAutoHeartbeatUiState, hostReady: Boolean,
    onEnable: () -> Unit, onDisable: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Heartbeat định kỳ", style = MaterialTheme.typography.titleSmall)
            Text(gmsAutoHeartbeatHeadline(state), style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = state.configured,
            onCheckedChange = { if (it) onEnable() else onDisable() },
            enabled = !state.stopPending && (state.configured || (hostReady && !state.busy)),
            modifier = Modifier.semantics { contentDescription = "Công tắc heartbeat định kỳ" })
    }
    Text(state.detail, style = MaterialTheme.typography.bodySmall)
    Text(gmsAutoHeartbeatScopeText(state),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (!hostReady && !state.configured) Text("Cần bật tự động bảo vệ và kết nối Shizuku trước.",
        style = MaterialTheme.typography.bodySmall)
    if (state.requiresConfirmation && !state.stopPending && !state.busy && hostReady)
        TextButton(onClick = onEnable) { Text("Xác nhận lại heartbeat") }
}

@Composable
internal fun GmsAutoHeartbeatConfirmation(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text("Bật heartbeat định kỳ?") },
        text = { Text("Cho phép Guardian lưu quyền heartbeat mới để nối lại sau khi dịch vụ, ứng dụng hoặc máy khởi động lại. Cần phần tự động bảo vệ và Shizuku sẵn sàng, nhận dạng bản cài GMS khớp và đạt kiểm tra an toàn; Guardian không tự khởi động Shizuku. Mỗi phiên mới chờ lại ít nhất 15 phút, có thể trễ khi máy ngủ, không đảm bảo sửa được kết nối hay thông báo sẽ về. Thao tác cũ chưa rõ kết quả, chưa kết thúc hoặc chưa xác nhận dừng vẫn chặn việc nối lại và không được gửi lại.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Bật heartbeat") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } })
}
