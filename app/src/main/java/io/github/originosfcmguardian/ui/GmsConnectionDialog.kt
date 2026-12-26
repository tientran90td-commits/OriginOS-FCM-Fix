package io.github.originosfcmguardian.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import io.github.originosfcmguardian.core.gms.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GmsConnectionUiState(
    val visible: Boolean = false, val busy: Boolean = false,
    val observation: GmsConnectionObservation? = null,
    val networkBackground: String = "Chưa đọc", val networkKey: String? = null,
    val networkChanged: Boolean = false,
    val networkTrackingAvailable: Boolean = false,
    val heartbeatBusy: Boolean = false,
    val heartbeatStatus: GmsHeartbeatStatus? = null,
    val readAttempted: Boolean = false,
    val readCompletedAtElapsedMillis: Long? = null,
    val automaticObservationAtReadCompletion: GmsConnectionObservation? = null,
)

internal fun gmsHeartbeatMessage(status: GmsHeartbeatStatus): String = when (status) {
    GmsHeartbeatStatus.NOT_SENT -> "Chưa gửi heartbeat, hãy kiểm tra kết nối và quyền Shizuku."
    GmsHeartbeatStatus.REQUESTED -> "Đã yêu cầu heartbeat."
    GmsHeartbeatStatus.UNKNOWN -> "Không xác nhận được kết quả, hãy đọc lại trạng thái kết nối."
}
internal data class GmsNetworkContext(val key: String, val summary: String)
internal fun gmsNetworkContext(context: Context): GmsNetworkContext = runCatching {
    val cm = context.getSystemService(ConnectivityManager::class.java)
    val network = cm.activeNetwork
    val caps = network?.let(cm::getNetworkCapabilities)
    val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    val cell = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
    val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    GmsNetworkContext("${network?.networkHandle}:$wifi:$cell:$vpn:$validated",
        "${when { vpn -> "VPN"; wifi -> "Wi-Fi"; cell -> "Mạng di động"; network != null -> "Mạng khác"; else -> "Không có mạng mặc định" }}; hệ thống xác minh=${if (validated) "có" else "không"}")
}.getOrElse { GmsNetworkContext("unknown", "Không đọc được thông tin mạng mặc định") }

internal fun gmsSampleHeadline(sample: GmsConnectionObservation.Sample, nowElapsed: Long, networkChanged: Boolean): String = when {
    networkChanged -> "Mạng đã đổi, hãy đọc lại."
    !sample.isFresh(nowElapsed) -> "Thông tin đã cũ, hãy đọc lại."
    else -> "Chưa rõ trạng thái kết nối FCM"
}

internal fun gmsServiceHeadline(sample: GmsConnectionObservation.Sample, nowElapsed: Long, networkChanged: Boolean): String {
    val source = sample.gcmService
    val sampledElapsed = source.elapsedRealtimeMillis
    return when {
        networkChanged -> "Mạng đã đổi, hãy đọc lại."
        sampledElapsed == null || source.completeness != SourceCompleteness.COMPLETE ||
            source.state == GcmConnectionState.UNKNOWN -> "Chưa rõ trạng thái kết nối FCM"
        !sample.isFresh(nowElapsed) || nowElapsed < sampledElapsed ||
            nowElapsed - sampledElapsed > 30_000 -> "Thông tin đã cũ, hãy đọc lại."
        source.state == GcmConnectionState.REPORTED_CONNECTED ->
            "FCM đã kết nối · ${gmsConnectedDurationText(source.connectedDurationMillis)}"
        source.state == GcmConnectionState.SERVICE_ABSENT -> "Dịch vụ FCM chưa chạy"
        else -> "FCM đã mất kết nối"
    }
}

/** Fixed GMS-reported duration for this read; never extrapolate from clocks or socket evidence. */
internal fun gmsConnectedDurationText(durationMillis: Long?): String {
    if (durationMillis == null || durationMillis < 0) return "Chưa rõ thời gian kết nối"
    val seconds = durationMillis / 1_000
    val duration = when {
        seconds < 60 -> "${seconds} giây"
        seconds < 3_600 -> "${seconds / 60} phút ${seconds % 60} giây"
        else -> "${seconds / 3_600} giờ ${seconds % 3_600 / 60} phút ${seconds % 60} giây"
    }
    return "Đã kết nối $duration"
}

internal fun gmsObservationUpdateText(sample: GmsConnectionObservation.Sample): String {
    val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        .format(Date(sample.gcmService.observedAtMillis ?: sample.observedAtMillis))
    return "Cập nhật $time"
}

@Composable
fun GmsConnectionDialog(state: GmsConnectionUiState, onRead: () -> Unit, onDismiss: () -> Unit,
                        onHeartbeat: () -> Unit, manualHeartbeatAllowed: Boolean = true) {
    val nowElapsed = fcmPresentationClock(state.observation)
    val status = fcmConnectionStatus(state.observation, nowElapsed,
        networkInvalid = state.networkChanged, networkTrackingUnavailable = !state.networkTrackingAvailable)
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Kết nối FCM") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(status.text, modifier = Modifier.clearAndSetSemantics { contentDescription = status.accessibilityLabel },
                style = MaterialTheme.typography.titleMedium)
            if (state.busy) Text(if (state.heartbeatBusy) "Đang yêu cầu heartbeat…" else "Đang đọc…")
            OutlinedButton(onClick = onHeartbeat, enabled = !state.busy && manualHeartbeatAllowed) { Text("Gửi heartbeat một lần") }
            if (!manualHeartbeatAllowed) Text("Hãy tắt bảo vệ FCM trước rồi mới yêu cầu heartbeat.")
            state.heartbeatStatus?.let { Text(gmsHeartbeatMessage(it)) }
            if (state.observation == null || state.observation is GmsConnectionObservation.Unknown)
                Text("Hãy chắc chắn Shizuku đã được cấp quyền rồi đọc lại.", style = MaterialTheme.typography.bodySmall)
            if (state.observation is GmsConnectionObservation.Sample && !state.networkTrackingAvailable)
                Text("Không xác nhận được thay đổi mạng, hãy đọc lại.", style = MaterialTheme.typography.bodySmall)
        } },
        confirmButton = { TextButton(onClick = onRead, enabled = !state.busy) { Text("Đọc một lần") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (state.busy) "Hủy và đóng" else "Đóng") } })
}
