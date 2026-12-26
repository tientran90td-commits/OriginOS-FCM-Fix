package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.originosfcmguardian.fcmrecovery.FcmRecoveryUiState

@Composable internal fun FcmRecoveryControls(state: FcmRecoveryUiState, hostReady: Boolean,
    onEnable: () -> Unit, onDisable: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Khôi phục FCM", style = MaterialTheme.typography.titleSmall)
            Text(when { state.storageBlocked -> "Bản ghi bất thường · đã tạm dừng"; state.busy -> "Đang kiểm tra";
                state.requiresConfirmation -> "Chờ xác nhận lại"; state.configured -> "Đã bật"; else -> "Chưa bật" },
                style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = state.configured,
            onCheckedChange = { if (it) onEnable() else onDisable() },
            enabled = state.configured || hostReady && !state.busy && !state.storageBlocked,
            modifier = Modifier.semantics { contentDescription = "Công tắc khôi phục FCM" })
    }
    Text(state.detail, style = MaterialTheme.typography.bodySmall)
    Text("Tạm dừng khi tắt công tắc tổng hoặc Shizuku không hoạt động. Tự kiểm tra khi dịch vụ chạy lại.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.requiresConfirmation && hostReady && !state.busy)
        TextButton(onClick = onEnable) { Text("Xác nhận lại quyền khôi phục") }
}

@Composable internal fun FcmRecoveryConfirmation(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Bật khôi phục FCM?") },
        text = { Text("Cho phép Guardian thử khôi phục FCM khi phần bảo vệ và Shizuku sẵn sàng, nhận dạng khớp và có mạng. Thử một lần khi thiếu dịch vụ; nếu vẫn mất kết nối thì thử lại với khoảng cách dài dần, sau đó tối đa mỗi nửa giờ một lần. Không gửi lặp khi chưa rõ kết quả. Chỉ lưu tóm tắt trạng thái, không lưu nội dung tin nhắn; kết nối lại không đảm bảo thông báo sẽ về.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Bật khôi phục") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } })
}
