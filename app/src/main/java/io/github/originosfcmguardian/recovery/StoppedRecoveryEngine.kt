package io.github.originosfcmguardian.recovery

import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.StoppedRecoveryRequest
import io.github.originosfcmguardian.autostart.StoppedRecoveryProbe
import io.github.originosfcmguardian.autostart.StoppedRecoveryPreflight
import io.github.originosfcmguardian.autostart.StoppedRecoveryReadback
import io.github.originosfcmguardian.autostart.preflightStoppedRecovery
import io.github.originosfcmguardian.autostart.classifyStoppedRecoveryReadback
import io.github.originosfcmguardian.privileged.StoppedTargetObservation
import java.util.concurrent.CancellationException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeoutException

internal enum class RecoveryFailureStage { INITIAL_READ, CAPABILITY, CLAIM, FINAL_READ, UNSTOP, READBACK }
internal enum class RecoveryFailureKind { REJECTED_EXECUTION, TIMED_OUT, INTERRUPTED, UNKNOWN }

/** Only fixed exception categories are diagnostic evidence; never expose messages or stack traces. */
internal fun recoveryFailureKind(failure: Throwable): RecoveryFailureKind {
    var current: Throwable? = failure
    repeat(4) {
        when (current) {
            is RejectedExecutionException -> return RecoveryFailureKind.REJECTED_EXECUTION
            is TimeoutException -> return RecoveryFailureKind.TIMED_OUT
            is InterruptedException, is CancellationException -> return RecoveryFailureKind.INTERRUPTED
        }
        current = current?.cause
    }
    return RecoveryFailureKind.UNKNOWN
}

/** Service-owned fresh observations. The claim is the irreversible dispatch boundary, never replayed. */
internal class StoppedRecoveryEngine(
    private val observe: (Long) -> StoppedTargetObservation,
    private val claim: (Long) -> Boolean,
    private val active: () -> Boolean,
    private val unstop: () -> Int,
) {
    fun recover(id: Long, expected: SelectedTargetIdentity, capable: () -> Boolean = { true }): StoppedRecoveryResult {
        var claimed = false
        var commandSucceeded = false
        var stage = RecoveryFailureStage.INITIAL_READ
        fun result(outcome: StoppedRecoveryOutcome, detail: String) = StoppedRecoveryResult(outcome, detail,
            commandSucceeded = commandSucceeded)
        fun guard(observation: StoppedTargetObservation): StoppedRecoveryPreflight {
            if (observation.requestId != id) return StoppedRecoveryPreflight.Blocked(io.github.originosfcmguardian.autostart.RecoveryBlockReason.INVALID_REQUEST)
            val known = observation as? StoppedTargetObservation.Known
            return preflightStoppedRecovery(StoppedRecoveryRequest(id, expected), StoppedRecoveryProbe(
                true, expected, known?.fingerprint, known?.currentUser, known?.serviceUid == 2000,
                known?.serviceUid, known?.identity, known?.exclusiveUidOwner, known?.stopped,
                known?.qualifiedRecipient == true,
            ))
        }
        return try {
            check(active()) { "Thao tác bị ngắt" }
            when (val preflight = guard(observe(id))) {
                StoppedRecoveryPreflight.NoWriteNeeded -> return result(StoppedRecoveryOutcome.NO_WRITE_NEEDED, "Đã gỡ trạng thái buộc dừng, chưa kiểm chứng việc nhận tin")
                is StoppedRecoveryPreflight.Blocked -> return result(StoppedRecoveryOutcome.BLOCKED, "Bị chặn trước khi chạy: ${preflight.reason}")
                StoppedRecoveryPreflight.ReadyForServerRecheck -> Unit
            }
            stage = RecoveryFailureStage.CAPABILITY
            check(active()) { "Thao tác bị ngắt" }
            if (!capable()) return result(StoppedRecoveryOutcome.BLOCKED, "Tạm thời không dùng được giao diện khôi phục của hệ thống")
            stage = RecoveryFailureStage.CLAIM
            check(claim(id)) { "Yêu cầu đã dùng hoặc không có bản ghi lưu trữ" }
            claimed = true
            stage = RecoveryFailureStage.FINAL_READ
            check(active()) { "Thao tác bị ngắt sau khi gửi lệnh" }
            // Claim/callback IO may take time: independently repeat all guards immediately before write.
            when (val finalGuard = guard(observe(id))) {
                StoppedRecoveryPreflight.NoWriteNeeded -> return result(StoppedRecoveryOutcome.NO_WRITE_NEEDED, "Đã gỡ trạng thái buộc dừng, chưa kiểm chứng việc nhận tin")
                is StoppedRecoveryPreflight.Blocked -> return result(StoppedRecoveryOutcome.UNCONFIRMED, "Không kiểm tra được sau khi gửi lệnh: ${finalGuard.reason}, hãy kiểm tra lại trước")
                StoppedRecoveryPreflight.ReadyForServerRecheck -> Unit
            }
            stage = RecoveryFailureStage.UNSTOP
            check(active()) { "Thao tác bị ngắt sau khi gửi lệnh" }
            val exit = unstop()
            commandSucceeded = exit == 0
            stage = RecoveryFailureStage.READBACK
            check(active()) { "Thao tác bị ngắt sau khi chạy" }
            val after = (observe(id) as? StoppedTargetObservation.Known)?.takeIf { it.requestId == id && it.hasVerifiedPackageUid }
            check(active()) { "Bị ngắt khi đọc kết quả" }
            when (classifyStoppedRecoveryReadback(StoppedRecoveryRequest(id, expected), after?.identity, after?.stopped)) {
                StoppedRecoveryReadback.FLAG_CLEARED -> result(StoppedRecoveryOutcome.FLAG_CLEARED, "Đã xác nhận gỡ trạng thái buộc dừng; chưa kiểm chứng việc nhận tin (exit=$exit)")
                StoppedRecoveryReadback.STILL_STOPPED -> result(StoppedRecoveryOutcome.STILL_STOPPED, "Ứng dụng vẫn đang bị buộc dừng; chưa kiểm chứng việc nhận tin (exit=$exit)")
                StoppedRecoveryReadback.UNCONFIRMED -> result(StoppedRecoveryOutcome.UNCONFIRMED, "Kết quả đang chờ xác nhận, hãy kiểm tra lại trước")
            }
        } catch (failure: Throwable) {
            result(if (claimed) StoppedRecoveryOutcome.UNCONFIRMED else StoppedRecoveryOutcome.BLOCKED,
                (if (claimed) "Kết quả lệnh đã gửi đang chờ xác nhận, hãy kiểm tra lại trước" else "Chưa chạy: phần kiểm tra, bản ghi hoặc kết nối chưa sẵn sàng") +
                    " [stage=$stage error=${recoveryFailureKind(failure)}]")
        }
    }
}

internal object RecoveryResultCodec {
    fun encode(result: StoppedRecoveryResult) = result.outcome.name + "|" + result.detail.take(192) + "|" + if (result.commandSucceeded) "1" else "0"
    fun decode(raw: String?): StoppedRecoveryResult {
        return runCatching {
            require(raw != null && raw.length <= 256)
            val fields = raw.split('|', limit = 3); require(fields.size in 2..3 && fields[1].length <= 192)
            require(fields.size == 2 || fields[2] in setOf("0", "1"))
            StoppedRecoveryResult(StoppedRecoveryOutcome.valueOf(fields[0]), fields[1],
                commandSucceeded = fields.size == 3 && fields[2] == "1")
        }.getOrElse { StoppedRecoveryResult(StoppedRecoveryOutcome.UNCONFIRMED, "Không có kết quả từ dịch vụ, hãy kiểm tra lại trước") }
    }
}
