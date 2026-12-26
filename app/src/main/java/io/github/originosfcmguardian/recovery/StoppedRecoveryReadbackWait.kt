package io.github.originosfcmguardian.recovery

import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.privileged.StoppedTargetObservation
import java.util.concurrent.TimeUnit

/** Finite post-command observation only. This function cannot issue or retry a mutation. */
internal fun awaitStoppedRecoveryReadback(
    identity: SelectedTargetIdentity,
    initial: StoppedRecoveryResult,
    read: () -> StoppedTargetObservation,
    active: () -> Boolean,
    pause: () -> Unit = { Thread.sleep(1_000) },
    nowNanos: () -> Long = System::nanoTime,
): StoppedRecoveryResult {
    if (initial.outcome != StoppedRecoveryOutcome.STILL_STOPPED) return initial
    val deadline = nowNanos() + TimeUnit.SECONDS.toNanos(8)
    fun unknown() = StoppedRecoveryResult(StoppedRecoveryOutcome.UNCONFIRMED, "Kết quả khôi phục đang chờ xác nhận, hãy xem lại kết quả; lệnh sẽ không chạy lặp")
    return try {
        repeat(8) {
            if (!active()) return unknown()
            pause()
            if (!active()) return unknown()
            if (nowNanos() > deadline) return initial
            val observation = read() as? StoppedTargetObservation.Known ?: return unknown()
            if (!active()) return unknown()
            if (observation.identity != identity || !observation.hasVerifiedPackageUid) return unknown()
            if (nowNanos() > deadline) return unknown()
            if (!observation.stopped) return StoppedRecoveryResult(
                StoppedRecoveryOutcome.FLAG_CLEARED, "Thành công: đã gỡ trạng thái buộc dừng, thông báo có về không cần xem riêng",
                commandSucceeded = initial.commandSucceeded,
            )
        }
        StoppedRecoveryResult(StoppedRecoveryOutcome.STILL_STOPPED, "Chưa thành công: ứng dụng vẫn bị buộc dừng trong thời gian theo dõi",
            commandSucceeded = initial.commandSucceeded)
    } catch (_: Exception) { unknown() }
}
