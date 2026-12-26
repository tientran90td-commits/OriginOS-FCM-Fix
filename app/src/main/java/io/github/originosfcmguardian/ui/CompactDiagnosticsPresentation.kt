package io.github.originosfcmguardian.ui

import io.github.originosfcmguardian.core.gms.GmsConnectionObservation
import io.github.originosfcmguardian.privileged.ShizukuStatus

internal fun gmsConnectionSummary(state: GmsConnectionUiState, nowElapsed: Long): String = when {
    state.busy -> "Đang theo dõi một lần…"
    state.observation is GmsConnectionObservation.Sample -> if (state.observation.gcmService.userId != null)
        gmsServiceHeadline(state.observation, nowElapsed, state.networkChanged || !state.networkTrackingAvailable)
        else gmsSampleHeadline(state.observation, nowElapsed, state.networkChanged || !state.networkTrackingAvailable)
    state.observation is GmsConnectionObservation.Unknown -> "Không đọc được nguồn; chưa rõ kết nối hiện tại"
    else -> "Chưa đọc lần nào; chưa rõ kết nối hiện tại"
}

/** Fixed issue categories only; no raw fields, tokens or private event payloads in the overview. */
internal fun diagnosticIssues(state: HomeUiState): List<String> = buildList {
    if (state.shizuku.status != ShizukuStatus.READY_SHELL) add("Shizuku chưa sẵn sàng, hãy xem lại Chế độ hoạt động.")
    if (state.targetSelectionStoreCorrupt) add("Bản ghi ứng dụng bị hỏng, hãy xử lý ở trang Ứng dụng.")
    if (state.stoppedRecovery.needsReconcile) add("Lần khôi phục trước đang chờ xác nhận, hãy kiểm tra lại.")
    if (state.stoppedRecovery.storageBlocked) add("Bộ nhớ bản ghi bất thường, đã tạm dừng khôi phục.")
    if (state.automaticProtection.revocationSaveFailed) add("Tắt bị lỗi, hãy thử lại.")
    if (state.targetSelectionLoadState == HomeSourceLoadState.FAILED)
        add("Đọc một số bản ghi bị lỗi, hãy thử lại.")
}

internal fun diagnosticSummary(state: HomeUiState): String = when {
    diagnosticIssues(state).isNotEmpty() -> "Cần xử lý"
    !state.stoppedRecovery.loaded || state.targetSelectionLoadState == HomeSourceLoadState.LOADING ->
        "Đang đọc bản ghi…"
    else -> "Chưa có vấn đề nào cần xử lý"
}

internal fun recentDiagnosticActions(state: HomeUiState): List<String> = buildList {
    state.automaticProtection.lastOutcome?.let { add("Tự động khôi phục gần nhất: ${recoveryOutcomeSummary(it)}") }
    state.stoppedRecovery.receiptOutcome?.let { add("Khôi phục lần trước: ${recoveryOutcomeSummary(it.name)}") }
}.take(3)

private fun recoveryOutcomeSummary(outcome: String): String = when (outcome) {
    "FLAG_CLEARED" -> "Đã xác nhận gỡ trạng thái buộc dừng"
    "NO_WRITE_NEEDED" -> "Không cần khôi phục"
    "STILL_STOPPED" -> "Vẫn đang bị buộc dừng"
    "UNCONFIRMED" -> "Kết quả chờ xác nhận"
    else -> "Chưa xong, hãy xem phần tóm tắt vấn đề"
}
