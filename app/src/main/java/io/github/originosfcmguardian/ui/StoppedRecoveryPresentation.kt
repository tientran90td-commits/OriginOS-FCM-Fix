package io.github.originosfcmguardian.ui

import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.SelectedTargetUiState
import io.github.originosfcmguardian.autostart.TargetAutostartStatus
import io.github.originosfcmguardian.autostart.TargetStoppedStatus
import io.github.originosfcmguardian.autostart.isRecoveryTargetPackage
import io.github.originosfcmguardian.recovery.StoppedRecoveryOutcome
import io.github.originosfcmguardian.recovery.StoppedRecoverySource
import io.github.originosfcmguardian.recovery.StoppedRecoveryStage

enum class StoppedRecoveryPhase { IDLE, RECOVERING, SUCCESS, FAILED, UNCONFIRMED }

internal enum class RecoveryActionPresentation { HIDDEN, OFFER, RECOVERING, SUCCESS }
internal enum class TargetStatusTone { SUCCESS, FAILURE, UNCERTAIN, NEUTRAL }
internal data class TargetStatusPresentation(val text: String, val tone: TargetStatusTone)

/** Presentation only: eligibility never replaces the service's fresh write guards. */
data class StoppedRecoveryUiState(
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val storageBlocked: Boolean = false,
    val needsReconcile: Boolean = false,
    val recordIdentity: SelectedTargetIdentity? = null,
    val recordedAtMillis: Long? = null,
    val message: String? = null,
    val confirmationIdentity: SelectedTargetIdentity? = null,
    val phase: StoppedRecoveryPhase = StoppedRecoveryPhase.IDLE,
    val activeIdentity: SelectedTargetIdentity? = null,
    val receiptOutcome: StoppedRecoveryOutcome? = null,
    val showSuccessButton: Boolean = false,
    val recordSource: StoppedRecoverySource? = null,
    val recordStage: StoppedRecoveryStage? = null,
    /** Journal outcome only; receiptOutcome may describe a different, latest UI operation. */
    val recordOutcome: StoppedRecoveryOutcome? = null,
)

internal fun stoppedRecoveryActionPresentation(
    target: SelectedTargetUiState,
    recovery: StoppedRecoveryUiState,
    eligible: Boolean,
): RecoveryActionPresentation = when {
    recovery.phase == StoppedRecoveryPhase.RECOVERING && recovery.activeIdentity == target.identity ->
        RecoveryActionPresentation.RECOVERING
    recovery.showSuccessButton && recovery.phase == StoppedRecoveryPhase.SUCCESS &&
        recovery.recordStage != StoppedRecoveryStage.RECONCILED &&
        !recovery.needsReconcile &&
        recovery.recordIdentity == target.identity &&
        recovery.receiptOutcome == StoppedRecoveryOutcome.FLAG_CLEARED && target.hasKnownClearedFlag() ->
        RecoveryActionPresentation.SUCCESS
    eligible -> RecoveryActionPresentation.OFFER
    else -> RecoveryActionPresentation.HIDDEN
}

internal fun targetWakePresentation(target: SelectedTargetUiState, checking: Boolean = false): TargetStatusPresentation = when {
    checking -> TargetStatusPresentation("Đang kiểm tra…", TargetStatusTone.NEUTRAL)
    target.status == TargetAutostartStatus.IDENTITY_CHANGED ->
        TargetStatusPresentation("Ứng dụng đã thay đổi, hãy chọn lại", TargetStatusTone.UNCERTAIN)
    else -> when (target.stoppedSnapshot.status) {
        TargetStoppedStatus.NOT_STOPPED -> TargetStatusPresentation("Được phép chạy nền", TargetStatusTone.SUCCESS)
        TargetStoppedStatus.STOPPED -> TargetStatusPresentation("Bị hạn chế chạy nền", TargetStatusTone.FAILURE)
        TargetStoppedStatus.IDENTITY_CHANGED -> TargetStatusPresentation("Ứng dụng đã thay đổi, hãy chọn lại", TargetStatusTone.UNCERTAIN)
        TargetStoppedStatus.NOT_CHECKED -> TargetStatusPresentation("Chưa kiểm tra", TargetStatusTone.NEUTRAL)
        TargetStoppedStatus.UNKNOWN -> TargetStatusPresentation("Chưa rõ trạng thái, hãy kiểm tra lại", TargetStatusTone.UNCERTAIN)
    }
}

internal fun stoppedRecoveryReceiptPresentation(
    recovery: StoppedRecoveryUiState,
    target: SelectedTargetUiState?,
): TargetStatusPresentation? {
    if (recovery.phase == StoppedRecoveryPhase.RECOVERING) return null
    val sameIdentity = target != null && target.identity == recovery.recordIdentity &&
        target.status != TargetAutostartStatus.IDENTITY_CHANGED &&
        target.stoppedSnapshot.status != TargetStoppedStatus.IDENTITY_CHANGED
    return when {
        recovery.recordStage == StoppedRecoveryStage.RECONCILED && !recovery.needsReconcile && !recovery.storageBlocked -> {
            val observation = when (recovery.receiptOutcome) {
                StoppedRecoveryOutcome.STILL_STOPPED -> "Lần kiểm tra trước: vẫn bị hạn chế, kết quả khôi phục chờ xác nhận"
                StoppedRecoveryOutcome.FLAG_CLEARED -> "Lần kiểm tra trước: được phép chạy nền, kết quả khôi phục chờ xác nhận"
                else -> "Lần kiểm tra trước: kết quả khôi phục chờ xác nhận"
            }
            TargetStatusPresentation(
                observation,
                TargetStatusTone.NEUTRAL,
            )
        }
        recovery.phase == StoppedRecoveryPhase.IDLE && !recovery.needsReconcile && !recovery.storageBlocked &&
            recovery.receiptOutcome != null && recovery.receiptOutcome != StoppedRecoveryOutcome.UNCONFIRMED -> {
            val history = when (recovery.receiptOutcome) {
                StoppedRecoveryOutcome.FLAG_CLEARED -> "Lần khôi phục trước: đã gỡ hạn chế"
                StoppedRecoveryOutcome.STILL_STOPPED -> "Lần khôi phục trước: vẫn bị hạn chế"
                StoppedRecoveryOutcome.NO_WRITE_NEEDED -> "Lần kiểm tra trước: không cần khôi phục"
                else -> "Lần khôi phục trước: chưa xong"
            }
            TargetStatusPresentation(
                history,
                TargetStatusTone.NEUTRAL,
            )
        }
        sameIdentity && recovery.phase == StoppedRecoveryPhase.SUCCESS && !recovery.needsReconcile &&
            target.hasKnownClearedFlag() &&
            recovery.receiptOutcome == StoppedRecoveryOutcome.FLAG_CLEARED ->
            TargetStatusPresentation("Thành công: đã gỡ trạng thái buộc dừng", TargetStatusTone.SUCCESS)
        sameIdentity && recovery.phase == StoppedRecoveryPhase.SUCCESS && !recovery.needsReconcile &&
            target.hasKnownClearedFlag() &&
            recovery.receiptOutcome == StoppedRecoveryOutcome.NO_WRITE_NEEDED ->
            TargetStatusPresentation("Không cần khôi phục: ứng dụng không bị dừng", TargetStatusTone.SUCCESS)
        sameIdentity && target.stoppedSnapshot.status == TargetStoppedStatus.STOPPED &&
            recovery.phase == StoppedRecoveryPhase.FAILED ->
            TargetStatusPresentation("Khôi phục lỗi: ứng dụng vẫn bị buộc dừng", TargetStatusTone.FAILURE)
        recovery.receiptOutcome != null || recovery.needsReconcile || recovery.storageBlocked ||
            recovery.phase == StoppedRecoveryPhase.UNCONFIRMED ->
            TargetStatusPresentation("Chưa rõ kết quả: hãy kiểm tra lại hoặc xem kết quả lần trước", TargetStatusTone.UNCERTAIN)
        else -> null
    }
}

private fun SelectedTargetUiState.hasKnownClearedFlag(): Boolean =
    status != TargetAutostartStatus.IDENTITY_CHANGED && stoppedSnapshot.status == TargetStoppedStatus.NOT_STOPPED

internal fun canOfferStoppedRecovery(
    target: SelectedTargetUiState,
    recovery: StoppedRecoveryUiState,
    selectionReady: Boolean,
    supportedFirmware: Boolean,
    shellReady: Boolean,
    otherReadBusy: Boolean,
): Boolean = isRecoveryTargetPackage(target.identity.packageName) &&
    target.status != TargetAutostartStatus.IDENTITY_CHANGED &&
    target.stoppedSnapshot.status == TargetStoppedStatus.STOPPED &&
    recovery.loaded && !recovery.busy && recovery.phase != StoppedRecoveryPhase.RECOVERING &&
    !recovery.storageBlocked && !recovery.needsReconcile &&
    selectionReady && supportedFirmware && shellReady && !otherReadBusy

internal fun recoveryConfirmationStillValid(
    confirmation: SelectedTargetIdentity?,
    targets: List<SelectedTargetUiState>,
    eligible: (SelectedTargetUiState) -> Boolean,
): Boolean = confirmation != null && targets.any { it.identity == confirmation && eligible(it) }
