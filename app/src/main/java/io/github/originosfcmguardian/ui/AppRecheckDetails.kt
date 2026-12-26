package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.originosfcmguardian.autostart.SelectedTargetUiState
import io.github.originosfcmguardian.autostart.TargetStoppedReadFailure
import io.github.originosfcmguardian.autostart.TargetStoppedStatus

/** A read snapshot only; a cleared flag is not confirmation of notification delivery. */
internal fun appRecheckResult(target: SelectedTargetUiState?, checking: Boolean): TargetStatusPresentation = when {
    target == null -> TargetStatusPresentation("Chưa có trạng thái ứng dụng", TargetStatusTone.UNCERTAIN)
    checking -> TargetStatusPresentation("Đang kiểm tra…", TargetStatusTone.NEUTRAL)
    target.stoppedSnapshot.status == TargetStoppedStatus.UNKNOWN && target.stoppedSnapshot.readFailure != null ->
        TargetStatusPresentation(when (target.stoppedSnapshot.readFailure) {
            TargetStoppedReadFailure.TIMED_OUT -> "Đọc quá giờ, hãy thử lại"
            TargetStoppedReadFailure.BUSY -> "Đang bận, hãy thử lại sau"
            else -> "Đọc lỗi, hãy thử lại"
        }, TargetStatusTone.UNCERTAIN)
    else -> targetWakePresentation(target).let { it.copy(text = "Kết quả: ${it.text}") }
}

@Composable
internal fun AppRecheckDetails(target: SelectedTargetUiState?, checking: Boolean, blocked: Boolean,
    onCheck: () -> Unit) {
    val result = appRecheckResult(target, checking)
    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onCheck, enabled = target != null && !checking && !blocked) {
            Text(if (checking) "Đang kiểm tra…" else "kiểm tra lại")
        }
        Text(result.text, color = result.tone.color(), style = MaterialTheme.typography.bodySmall)
    }
}
