package io.github.originosfcmguardian.ui

import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.originosfcmguardian.core.gms.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

internal data class FcmConnectionStatus(val text: String, val accessibilityLabel: String)

/** A sampled GMS duration, never a time of day or a locally extrapolated stopwatch. */
internal fun fcmDurationClock(durationMillis: Long?): String? {
    if (durationMillis == null || durationMillis < 0) return null
    val seconds = durationMillis / 1_000
    return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}

internal fun fcmRelativeUpdate(sampledElapsed: Long, nowElapsed: Long): String {
    if (nowElapsed < sampledElapsed) return "Chưa rõ thời điểm cập nhật"
    val seconds = (nowElapsed - sampledElapsed) / 1_000
    return when {
        seconds < 60 -> "Cập nhật ${seconds} giây trước"
        seconds < 3_600 -> "Cập nhật ${seconds / 60} phút trước"
        seconds < 86_400 -> "Cập nhật ${seconds / 3_600} giờ trước"
        else -> "Cập nhật ${seconds / 86_400} ngày trước"
    }
}

internal fun fcmConnectionStatus(observation: GmsConnectionObservation?, nowElapsed: Long,
    networkInvalid: Boolean = false, networkTrackingUnavailable: Boolean = false): FcmConnectionStatus {
    val sample = observation as? GmsConnectionObservation.Sample ?: return when (observation) {
        null -> FcmConnectionStatus("⚪ Chưa đọc", "Chưa đọc FCM")
        else -> FcmConnectionStatus("🟡 Không đọc được", "Không đọc được trạng thái FCM hiện tại")
    }
    val source = sample.gcmService
    val elapsed = source.elapsedRealtimeMillis
    val age = fcmRelativeUpdate(elapsed ?: sample.elapsedRealtimeMillis, nowElapsed)
    fun status(symbol: String, label: String) = FcmConnectionStatus("$symbol $label · $age", "FCM $label. $age")
    if (networkInvalid) return status("⚪", "Mạng đã đổi")
    if (networkTrackingUnavailable) return status("⚪", "Chưa rõ mạng")
    if (!sample.isFresh(nowElapsed) || elapsed != null &&
        (nowElapsed < elapsed || nowElapsed - elapsed > 30_000)) return status("⚪", "Thông tin đã cũ")
    if (elapsed == null || source.completeness != SourceCompleteness.COMPLETE ||
        source.state == GcmConnectionState.UNKNOWN) return status("🟡", "Chưa rõ trạng thái")
    return when (source.state) {
        GcmConnectionState.REPORTED_CONNECTED -> {
            val duration = fcmDurationClock(source.connectedDurationMillis)
            FcmConnectionStatus("🟢 ${duration ?: "Chưa rõ thời gian"} · $age",
                "FCM đã kết nối, thời gian kết nối lúc đọc: ${duration ?: "chưa rõ"}. $age")
        }
        GcmConnectionState.REPORTED_DISCONNECTED -> status("🔴", "Chưa kết nối")
        GcmConnectionState.SERVICE_ABSENT -> status("🔴", "Dịch vụ chưa chạy")
        GcmConnectionState.UNKNOWN -> status("🟡", "Chưa rõ trạng thái")
    }
}

/** Presentation only: ages existing data while visible; no reads, commands or background polling. */
@Composable
internal fun fcmPresentationClock(observation: GmsConnectionObservation?): Long {
    val owner = LocalLifecycleOwner.current
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(owner, observation) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                now = SystemClock.elapsedRealtime()
                delay(1_000)
            }
        }
    }
    return maxOf(now, SystemClock.elapsedRealtime())
}
