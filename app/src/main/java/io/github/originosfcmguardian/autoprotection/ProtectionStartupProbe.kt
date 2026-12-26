package io.github.originosfcmguardian.autoprotection

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import io.github.originosfcmguardian.autostart.TargetPackageProbe
import io.github.originosfcmguardian.autostart.TargetSelectionStore
import io.github.originosfcmguardian.recovery.AndroidRecoveryJournal
import rikka.shizuku.Shizuku

internal data class StartupProbeResult(val leases: List<TargetConsentLease>, val status: StartupEligibilityStatus,
    val invalidTargets: List<TargetConsentLease> = emptyList()) {
    /** Source compatibility for legacy test fixtures; runtime always consumes the full lease list. */
    constructor(token: DurableConsentToken?, status: StartupEligibilityStatus) : this(
        token?.let { listOf(TargetConsentLease(it.generation, TargetConsent.Legacy(it))) }.orEmpty(), status)
}

/** IO only. No target write, permission grant, consent upgrade or attempt reservation. */
internal class ProtectionStartupProbe(private val context: Context, private val store: ProtectionConsentStore) {
    fun read(expected: List<TargetConsentLease>? = null): StartupProbeResult {
        if (!context.getSystemService(UserManager::class.java).isUserUnlocked) {
            return StartupProbeResult(null, StartupEligibilityStatus.WAITING_UNLOCK)
        }
        val state = runCatching { store.readSnapshot() }
        val snapshot = state.getOrNull()
        val leases = snapshot?.let { root -> root.runnableConsents()
            .map { TargetConsentLease(root.generation, it) } }.orEmpty()
        if (expected != null && expected != leases) return StartupProbeResult(leases, StartupEligibilityStatus.BLOCKED_STORAGE)
        if (leases.isEmpty()) {
            return StartupProbeResult(leases, startupEligibility(StartupEligibilityInputs(
                authorityReadSuccessful = state.isSuccess, authority = state.getOrNull(), userUnlocked = true)))
        }
        val history = historySince(snapshot?.masterEnabledAtMillis ?: leases.minOf { it.consent.consentedAtMillis })
        val selectionRead = runCatching { TargetSelectionStore(context).load() }
        val selection = selectionRead.getOrNull()
        val journal = runCatching { AndroidRecoveryJournal.open(context).load().latest }
        val journalStatus = when {
            journal.isFailure -> RestartJournalStatus.CORRUPT
            journal.getOrNull()?.requiresReconcile == true -> RestartJournalStatus.PENDING
            else -> RestartJournalStatus.CLEAR
        }
        val authorization = store.checkRecoveryAuthorization(leases.first())
        val privilege = privilegeEvidence()
        val packageProbe = TargetPackageProbe(context)
        // Capture only PM inputs; storage, history, selection and privilege stay on this caller.
        val packageInputs = leases.map { lease -> StartupPackageInput(
            lease.consent.identity.copy(signerSha256 = lease.consent.identity.signerSha256.toList()),
            lease.consent !is TargetConsent.Legacy) }
        val packageRead = StartupTargetReader.read(packageInputs) { input ->
            StartupPackageEvidence(packageProbe.identity(input.identity),
                !input.requiresQualification || packageProbe.isRecoveryCandidate(input.identity))
        }
        val evidence = (packageRead as? StartupTargetReadResult.Complete)?.values
        // Unavailable batches expose no partial identity facts, including retirement candidates.
        val targets = leases.mapIndexed { index, lease -> StartupTargetEvidence(lease,
            evidence?.get(index)?.identity, selection?.singleOrNull { it == lease.consent.identity },
            evidence?.get(index)?.qualified ?: false) }
        val inputs = StartupEligibilityInputs(
            authorityReadSuccessful = state.isSuccess, authority = state.getOrNull(), userUnlocked = true,
            exitHistory = history, fingerprint = Build.FINGERPRINT, currentUser = Process.myUid() / 100_000,
            targets = targets, journal = journalStatus,
            budget = authorization, privilege = privilege,
            targetReadUnavailable = packageRead is StartupTargetReadResult.Unavailable,
        )
        return StartupProbeResult(leases, startupEligibility(inputs),
            confirmedInvalidTargetLeases(inputs, selectionRead.isSuccess))
    }

    internal fun historySince(masterEnabledAtMillis: Long): StartupExitHistoryStatus {
        val records = runCatching {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, STARTUP_EXIT_HISTORY_LIMIT)
                .map { record ->
                    val own = record.packageUid == Process.myUid() &&
                        (record.processName == context.packageName || record.processName.startsWith(context.packageName + ":"))
                    val main = own && record.processName == context.packageName
                    val reason = when {
                        own && record.reason == ApplicationExitInfo.REASON_USER_REQUESTED -> StartupExitReason.USER_REQUESTED
                        own && record.reason == ApplicationExitInfo.REASON_USER_STOPPED -> StartupExitReason.USER_STOPPED
                        main && record.reason == ApplicationExitInfo.REASON_CRASH -> StartupExitReason.CRASH
                        main && record.reason == ApplicationExitInfo.REASON_CRASH_NATIVE -> StartupExitReason.CRASH_NATIVE
                        main && record.reason == ApplicationExitInfo.REASON_ANR -> StartupExitReason.ANR
                        main && record.reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> StartupExitReason.INITIALIZATION_FAILURE
                        else -> StartupExitReason.OTHER
                    }
                    // Keep irrelevant entries as OTHER to retain the bounded-query saturation evidence.
                    StartupExitRecord(reason, record.timestamp)
                }
        }.getOrNull()
        return startupExitHistoryDecision(masterEnabledAtMillis, System.currentTimeMillis(), records)
    }

    companion object {
        fun privilegeEvidence(): RestartPrivilegeEvidence = runCatching {
            val alive = Shizuku.pingBinder()
            RestartPrivilegeEvidence(alive,
                if (alive) Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED else false,
                if (alive) Shizuku.getUid() else null, Process.myUid() / 100_000, true)
        }.getOrDefault(RestartPrivilegeEvidence())
    }
}

internal fun StartupEligibilityStatus.mayCreateWaitingSession(): Boolean = this in setOf(
    StartupEligibilityStatus.READY_TO_START, StartupEligibilityStatus.WAITING_BUDGET,
    StartupEligibilityStatus.WAITING_PRIVILEGE,
    StartupEligibilityStatus.WAITING_RECONCILIATION,
    StartupEligibilityStatus.WAITING_TARGET_READ,
)

internal fun StartupEligibilityStatus.description(): String = when (this) {
    StartupEligibilityStatus.OFF -> "Chưa bật tự động bảo vệ"
    StartupEligibilityStatus.NEEDS_EXPLICIT_CONSENT -> "Hãy xác nhận bật lại; quyền cũ không gồm tự chạy lại sau khi mở máy"
    StartupEligibilityStatus.WAITING_UNLOCK -> "Chờ mở khóa máy lần đầu, hiện chưa bảo vệ"
    StartupEligibilityStatus.WAITING_PRIVILEGE -> "Đang chờ Shizuku khởi động và cấp quyền, hiện chưa bảo vệ"
    StartupEligibilityStatus.STOPPED_BY_USER -> "Hệ thống có bản ghi bạn đã chủ động dừng, hãy xác nhận lại trong ứng dụng"
    StartupEligibilityStatus.BLOCKED_CRASH_LOOP -> "Phát hiện ứng dụng bị văng nhiều lần, đã tạm dừng; hãy kiểm tra rồi xác nhận lại"
    StartupEligibilityStatus.BLOCKED_IDENTITY -> "Nhận dạng bản cài, ứng dụng đã chọn hoặc phiên bản hệ thống đã thay đổi, hãy xác nhận lại"
    StartupEligibilityStatus.BLOCKED_RECONCILIATION -> "Bản ghi khôi phục đang chờ xác nhận hoặc không đọc được, hãy kiểm tra lại trước"
    StartupEligibilityStatus.BLOCKED_BUDGET -> "Không xác nhận được quyền đã lưu, hãy kiểm tra rồi xác nhận lại"
    StartupEligibilityStatus.BLOCKED_STORAGE -> "Không xác nhận được quyền hoặc bản ghi buộc dừng, chưa khởi động bảo vệ"
    StartupEligibilityStatus.WAITING_BUDGET -> "Vẫn giữ quyền, chờ xem lại điều kiện khôi phục; chưa kiểm chứng việc nhận tin"
    StartupEligibilityStatus.WAITING_RECONCILIATION -> "Vẫn giữ quyền, lần khôi phục trước đang chờ kiểm tra lại; đã chặn mọi lần tự động khôi phục"
    StartupEligibilityStatus.WAITING_TARGET_READ -> "Đọc nhận dạng ứng dụng bị quá giờ hoặc đang bận; vẫn giữ quyền, chờ lần kiểm tra đầy đủ tiếp theo, hiện chưa bảo vệ"
    StartupEligibilityStatus.READY_TO_START -> "Đã kiểm tra quyền và điều kiện chạy, đang khởi động kiểm tra"
}
