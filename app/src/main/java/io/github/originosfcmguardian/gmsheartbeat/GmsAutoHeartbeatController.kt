package io.github.originosfcmguardian.gmsheartbeat

import io.github.originosfcmguardian.core.gms.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class GmsAutoHeartbeatUiState(
    val configured: Boolean = false,
    val busy: Boolean = false,
    val active: Boolean = false,
    val paused: Boolean = false,
    val detail: String = "Chưa bật heartbeat định kỳ",
    val requiresConfirmation: Boolean = false,
    val stopPending: Boolean = false,
    val lastStatus: GmsHeartbeatStatus? = null,
    val durableConsent: Boolean = false,
    val consentVersion: Int? = null,
    val resumeAuthorized: Boolean = false,
    val waitingForHost: Boolean = false,
    val resumeBlocked: Boolean = false,
    val manualBlocked: Boolean = true,
    val lastReason: GmsHeartbeatReason? = null,
)

internal interface AutomaticHeartbeatBackend {
    val bundledEpochRequired: Boolean get() = false
    fun bundleAuthorized(epoch: String?): Boolean = !bundledEpochRequired
    /** Bounded enum diagnosis only; never exposes the observation's raw identity/dump. */
    val lastBindingRejection: GmsHeartbeatReason? get() = null
    val callerQualificationRequired: Boolean get() = false
    val manualUnknownSerial: Long get() = 0L
    suspend fun qualifyCaller(previous: GmsHeartbeatCallerIdentity?): GmsHeartbeatCallerQualification =
        GmsHeartbeatCallerQualification(null, GmsHeartbeatCallerReason.UNKNOWN)
    suspend fun freshBindingDigest(): String?
    suspend fun arm(generation: Long, digest: String): GmsAutoArmResult
    suspend fun request(session: GmsAutoSession, attempt: String): GmsHeartbeatResult
    /** True only for confirmed revoke or confirmed death of the retained endpoint. */
    suspend fun revoke(session: GmsAutoSession): Boolean
}

internal data class HeartbeatHost(val id: String, val eligible: suspend () -> Boolean,
    val backend: AutomaticHeartbeatBackend)

internal enum class BundledHeartbeatProvision { DEFERRED, ASSOCIATED, BLOCKED }

/** Migration does not normalize pending/UNKNOWN roots or manufacture fresh consent. */
internal fun cleanHeartbeatDaemonMigrationRoot(saved: HeartbeatSnapshot?): Boolean = saved == null ||
    saved.remoteSessionId == null && saved.pendingArm == null && saved.pendingAttempt == null &&
        saved.pause != HeartbeatPause.OFF_PENDING && (!saved.configured ||
        saved.pause == HeartbeatPause.WAITING_HOST && saved.resumeBlock == null &&
            saved.durableConsent != null && saved.callerIdentity != null && !saved.currentEpochUnknown())

/** Raw cold preference only. The daemon must independently qualify the previous process before arming. */
internal fun inertColdHeartbeatDaemonMigrationRoot(saved: HeartbeatSnapshot?): Boolean = saved != null &&
    saved.schemaVersion == 3 && saved.configured && saved.durableConsent?.version in 2..3 &&
    saved.callerIdentity != null && saved.resumeBlock == null && saved.pendingArm == null &&
    saved.pendingAttempt == null && saved.lastStatus != GmsHeartbeatStatus.UNKNOWN &&
    (saved.pause == null && saved.remoteSessionId != null ||
        saved.pause == HeartbeatPause.WAITING_HOST && saved.remoteSessionId == null)

/** Monotonic, completion-based deadlines. A long sleep never creates historical catch-up attempts. */
internal class HeartbeatDeadline {
    private var lastObserved: Long? = null
    private var deadline: Long? = null
    private var recheckMillis = GMS_HEARTBEAT_RECHECK_MILLIS
    fun reset(now: Long, result: GmsHeartbeatResult? = null) {
        require(now >= 0 && lastObserved?.let { now >= it } != false)
        lastObserved = now
        val retry = result?.canRecheckBeforeDispatch() == true
        deadline = Math.addExact(now, if (retry) recheckMillis else GMS_AUTO_HEARTBEAT_INTERVAL_MILLIS)
        recheckMillis = if (retry) (recheckMillis * 2).coerceAtMost(GMS_AUTO_HEARTBEAT_INTERVAL_MILLIS)
            else GMS_HEARTBEAT_RECHECK_MILLIS
    }
    fun remaining(now: Long): Long {
        require(now >= 0 && lastObserved?.let { now >= it } != false)
        lastObserved = now
        return (requireNotNull(deadline) - now).coerceAtLeast(0)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun waitHeartbeatDeadline(remaining: Long, manual: Channel<Unit>): Boolean = select {
    manual.onReceive { true }
    onTimeout(remaining) { false }
}

internal fun heartbeatResultNeedsConfirmation(result: GmsHeartbeatResult): Boolean =
    result.status != GmsHeartbeatStatus.REQUESTED && !result.canRecheckBeforeDispatch()

/** One heartbeat owner; its scope outlives UI and service cancellation solely to acknowledge revoke. */
internal class GmsAutoHeartbeatController(
    private val store: GmsAutoHeartbeatStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val wait: suspend (Long, Channel<Unit>) -> Boolean = ::waitHeartbeatDeadline,
) {
    private data class Armed(val host: HeartbeatHost, val session: GmsAutoSession, val revision: Long)
    private val mutable = MutableStateFlow(GmsAutoHeartbeatUiState())
    val state: StateFlow<GmsAutoHeartbeatUiState> = mutable.asStateFlow()
    private val io = Mutex()
    @Volatile private var initialized = false // io mutex; fast manual admission is conservative during initialization.
    private var host: HeartbeatHost? = null // synchronized(this)
    private var revision = 0L
    private var armed: Armed? = null
    private var retained: Armed? = null
    private var uncertainArm = false
    private var disabledLocally = false
    private var schedule: Job? = null
    private val manual = Channel<Unit>(Channel.CONFLATED)
    private var consentEpoch: String? = null // New explicit consent in THIS controller/process only.
    private var closedEpoch: String? = null // Original endpoint ACK/death proof, never read from disk.
    private var coldEpoch: String? = null // Candidate only; same-boot gone/new-boot proof is qualified separately.
    private var blockedLocally = false
    private var localBlock: HeartbeatResumeBlock? = null
    private var resumeJob: Job? = null
    private var resumeToken = 0L
    private var resumeNotBefore = 0L // Survives host-event/job replacement in this process, not durable authority.
    private val resumeWake = Channel<Unit>(Channel.CONFLATED)
    private var attemptPending = false // synchronous acceptance-driver admission only
    private var migrationPrepared = false
    private var migrationClosureEpoch: String? = null

    /** No storage or RPC here: original endpoint ownership is retained for the later drain. */
    fun prepareForDaemonMigration() = synchronized(this) {
        migrationPrepared = true
        migrationClosureEpoch = null
        host = null
        closeLocal()
    }

    suspend fun awaitDaemonMigrationDrain(): Boolean {
        if (!synchronized(this) { migrationPrepared }) return false
        fun rememberObservedClosure(saved: HeartbeatSnapshot?) = synchronized(this) {
            val epoch = saved?.durableConsent?.epoch
            migrationClosureEpoch = epoch?.takeIf {
                saved?.configured == true && closedEpoch == it && consentEpoch == it && !disabledLocally && !blockedLocally
            }
        }
        fun localWorkSettled(): Boolean = synchronized(this) {
            retained == null && armed == null && !uncertainArm && !attemptPending &&
                schedule == null && resumeJob == null
        } && scope.coroutineContext[Job]?.children?.none { !it.isCompleted } != false
        val alreadyClean = try { io.withLock {
            val saved = store.readForDaemonMigration()
            val settled = localWorkSettled()
            val clean = settled &&
                saved?.lastStatus != GmsHeartbeatStatus.UNKNOWN && cleanHeartbeatDaemonMigrationRoot(saved) &&
                (saved?.configured != true || inertColdHeartbeatDaemonMigrationRoot(saved))
            if (clean) rememberObservedClosure(saved)
            val inert = !clean && settled && inertColdHeartbeatDaemonMigrationRoot(saved)
            // Inert export never supplies an original-endpoint ACK or a new process qualification.
            if (inert) synchronized(this) { migrationClosureEpoch = null }
            clean || inert
        } } catch (_: Exception) { return false }
        if (alreadyClean) return true
        if (synchronized(this) { retained == null || uncertainArm }) return false
        // Existing stop jobs may precede us. The mutex covers all original arm/request journaling.
        val stopRevision = synchronized(this) { revision }
        stopRemote(false, HeartbeatPause.HOST_LOST, false, null, stopRevision)
        return try { io.withLock {
            val saved = store.readForDaemonMigration()
            val clean = localWorkSettled() &&
                saved?.lastStatus != GmsHeartbeatStatus.UNKNOWN && cleanHeartbeatDaemonMigrationRoot(saved) &&
                (saved?.configured != true || inertColdHeartbeatDaemonMigrationRoot(saved))
            if (clean) rememberObservedClosure(saved)
            clean
        } } catch (_: Exception) { false }
    }

    /** Memory proof only; a reconstructed WAITING_HOST file never sets closedEpoch. */
    fun migrationEndpointClosureAttested(): Boolean = synchronized(this) {
        migrationPrepared && migrationClosureEpoch != null && migrationClosureEpoch == closedEpoch &&
            migrationClosureEpoch == consentEpoch && retained == null && armed == null && !uncertainArm &&
            !disabledLocally && !blockedLocally
    }

    suspend fun initialize() = io.withLock {
        if (initialized) return@withLock
        initialized = true
        try {
            val saved = store.reconstruct()
            synchronized(this) {
                if (saved?.schemaVersion == 3 && saved.durableConsent?.version in 2..3 &&
                    saved.pause == HeartbeatPause.WAITING_HOST && saved.resumeBlock == null && saved.callerIdentity != null) {
                    consentEpoch = requireNotNull(saved.durableConsent).epoch; coldEpoch = consentEpoch
                }
            }
            publish(saved, if (saved == null) "Chưa bật heartbeat định kỳ" else if (saved.pause == HeartbeatPause.OFF_PENDING)
                "Không xác nhận được phiên cũ đã dừng, phiên bản này không tự khôi phục" else if (synchronized(this) { coldEpoch != null })
                "Chờ dịch vụ bảo vệ và Shizuku sẵn sàng để kiểm tra phiên cũ; sau khi nối lại sẽ chờ ít nhất 15 phút"
                else "Cần xác nhận lại mới chạy được trong phiên bảo vệ hiện tại")
            synchronized(this) { host?.id }?.let(::hostEligible)
        }
        catch (_: Exception) { storageFailure() }
    }

    fun attachHost(next: HeartbeatHost) {
        if (synchronized(this) { migrationPrepared }) return
        if (synchronized(this) { host?.id == next.id }) return
        val previous = synchronized(this) { host?.takeIf { it.id != next.id } }
        if (previous != null) endHost(previous.id)
        synchronized(this) { host = next }
        hostEligible(next.id)
    }

    /** Submission only: no disk, fresh GMS read, arm or revoke on the caller's receiver chain. */
    fun reattachForAcceptance(next: HeartbeatHost): Boolean = synchronized(this) {
        if (host?.id != next.id || armed == null || attemptPending || mutable.value.busy ||
            !mutable.value.active || !mutable.value.durableConsent || !mutable.value.resumeAuthorized ||
            blockedLocally || disabledLocally || consentEpoch == null) return false
        endHost(next.id)
        attachHost(next)
        true
    }

    /** Cheap service readiness hint. Repeated ticks merge; fresh reads are limited to 15-minute attempts. */
    fun hostEligible(id: String) {
        synchronized(this) {
            if (migrationPrepared) return
            if (host?.id != id || disabledLocally || blockedLocally || closedEpoch == null && coldEpoch == null || resumeJob?.isActive == true) return
            val token = Math.addExact(resumeToken, 1).also { resumeToken = it }
            resumeJob = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    while (synchronized(this@GmsAutoHeartbeatController) {
                        !disabledLocally && !blockedLocally && (closedEpoch != null || coldEpoch != null) && host != null
                    }) {
                        val remaining = synchronized(this@GmsAutoHeartbeatController) { (resumeNotBefore - clock()).coerceAtLeast(0) }
                        if (remaining > 0) { wait(remaining, resumeWake); continue }
                        var qualificationStarted = false // This attempt/job only; readiness is not a failed fresh read.
                        if (confirmInternal(durable = true, automatic = true,
                                onQualificationStarted = { qualificationStarted = true })) break
                        if (synchronized(this@GmsAutoHeartbeatController) { closedEpoch == null && coldEpoch == null || blockedLocally || disabledLocally || host == null }) break
                        // Attach can precede the target host's first successful readiness check.
                        // A cheap not-ready result consumes no read budget; the next existing host
                        // event/tick may try again, rather than waiting a full read-failure interval.
                        if (!qualificationStarted) break
                        // This backoff belongs to the consent, not the child/host. Reattachment cannot bypass it.
                        synchronized(this@GmsAutoHeartbeatController) { resumeNotBefore = Math.addExact(clock(), GMS_AUTO_HEARTBEAT_INTERVAL_MILLIS) }
                    }
                } finally { synchronized(this@GmsAutoHeartbeatController) { if (resumeToken == token) resumeJob = null } }
            }.also { it.start() }
        }
    }

    /** Privilege loss/master OFF/service replacement synchronously invalidates local admission. */
    fun endHost(id: String) {
        if (synchronized(this) { migrationPrepared }) return
        val shouldPause = synchronized(this) {
            if (host?.id != id) false else {
                host = null; closeLocal(); true
            }
        }
        if (shouldPause) queueStop(false, HeartbeatPause.HOST_LOST)
    }

    /** Host remains attached while paused, so a later explicit confirmation can freshly requalify it. */
    fun privilegeLost(id: String) {
        if (synchronized(this) { migrationPrepared }) return
        val shouldPause = synchronized(this) {
            if (host?.id != id || armed == null && retained == null && !uncertainArm) false else { closeLocal(); true }
        }
        if (shouldPause) queueStop(false, HeartbeatPause.HOST_LOST)
    }

    fun securityLost(id: String) {
        if (synchronized(this) { migrationPrepared }) return
        val matches = synchronized(this) { if (host?.id != id) false else { closeLocal(); true } }
        if (matches) queueStop(false, HeartbeatPause.RECONFIRM, block = HeartbeatResumeBlock.SECURITY_FAILURE)
    }

    fun disable() {
        if (synchronized(this) { migrationPrepared }) return
        synchronized(this) { disabledLocally = true; consentEpoch = null; closedEpoch = null; coldEpoch = null; closeLocal(); mutable.value = mutable.value.copy(configured = false,
            manualBlocked = true,
            active = false, busy = true, detail = "Đang tắt heartbeat định kỳ; yêu cầu đã được duyệt có thể vẫn có hiệu lực") }
        queueStop(true, HeartbeatPause.RECONFIRM)
    }

    suspend fun confirm(): Boolean = confirmInternal(durable = false)
    suspend fun confirmDurable(): Boolean = confirmInternal(durable = true)
    /** Only the bundled coordinator calls this. Exact child epoch reconciles parent/child crash windows.
     * Once ANY child consent was saved, never re-confirm this epoch on later polls. */
    suspend fun provisionBundled(epoch: String): BundledHeartbeatProvision {
        require(canonicalUuid(epoch)); initialize()
        val existing = io.withLock { store.read() }
        if (existing?.durableConsent?.epoch == epoch) {
            synchronized(this) { host?.id }?.let(::hostEligible)
            return if (existing.resumeBlock != null || existing.pendingArm != null || existing.pendingAttempt != null ||
                existing.currentEpochUnknown() || existing.pause in setOf(HeartbeatPause.OFF_PENDING, HeartbeatPause.RECONFIRM))
                BundledHeartbeatProvision.BLOCKED else BundledHeartbeatProvision.ASSOCIATED
        }
        val created = confirmInternal(durable = true, bundledEpoch = epoch)
        if (created) return BundledHeartbeatProvision.ASSOCIATED
        val after = io.withLock { store.read() }
        return if (after?.durableConsent?.epoch == epoch || mutable.value.stopPending || mutable.value.resumeBlocked ||
            runCatching { store.unsettledOperation() }.getOrDefault(true)) BundledHeartbeatProvision.BLOCKED
            else BundledHeartbeatProvision.DEFERRED
    }
    suspend fun manualHeartbeatAllowed(): Boolean {
        initialize()
        if (runCatching { store.unsettledOperation() }.getOrDefault(true)) return false
        return !mutable.value.manualBlocked && !mutable.value.busy
    }
    fun manualHeartbeatAllowedNow(): Boolean = initialized && !mutable.value.manualBlocked && !mutable.value.busy

    private suspend fun confirmInternal(durable: Boolean, automatic: Boolean = false,
        onQualificationStarted: (() -> Unit)? = null, bundledEpoch: String? = null): Boolean {
        initialize()
        return io.withLock {
            val entry = synchronized(this) {
                val failure = when {
                    migrationPrepared -> "Đang chuyển quyền thực hiện bảo vệ"
                    mutable.value.busy -> "Heartbeat định kỳ đang xử lý, thao tác hiện tại chưa xong"
                    armed != null -> "Heartbeat định kỳ đã được xác nhận trong phiên bảo vệ hiện tại"
                    retained != null -> "Chờ xác nhận dừng: chưa xác nhận đã thu hồi quyền của phiên cũ, chưa có quyền tự động gửi mới"
                    uncertainArm -> "Chưa rõ kết quả tạo phiên tự động cũ, chờ xác nhận dừng; chưa có quyền tự động gửi mới"
                    host == null -> "Chưa nối với phiên dịch vụ bảo vệ, chưa có quyền tự động gửi"
                    else -> null
                }
                if (failure != null) {
                    mutable.value = mutable.value.copy(detail = failure)
                    null
                } else {
                    // A new arm operation has a new local revision even on the same host/consent.
                    // Already queued old stop operations can never acquire its retained endpoint.
                    revision = Math.addExact(revision, 1)
                    if (!automatic) { resumeJob?.cancel(); resumeJob = null; resumeToken = Math.addExact(resumeToken, 1) }
                    Triple(requireNotNull(host), revision, requireNotNull(host).backend.manualUnknownSerial)
                }
            } ?: return@withLock false
            val owner = entry.first; val observedRevision = entry.second
            mutable.value = mutable.value.copy(busy = true,
                manualBlocked = mutable.value.manualBlocked || durable && !automatic && owner.backend.callerQualificationRequired,
                detail = "Đang kiểm tra phiên bảo vệ hiện tại và nhận dạng bản cài GMS")
            var prepared: HeartbeatSnapshot? = null
            var armStarted = false
            var armOperation: String? = null
            try {
                val previous = store.read()
                val childEpoch = if (automatic) previous?.durableConsent?.epoch else bundledEpoch
                if (owner.backend.bundledEpochRequired && !owner.backend.bundleAuthorized(childEpoch)) {
                    publish(previous, "Chưa có quyền duy trì trong quyền chung hiện tại; quyền riêng lẻ cũ không tự nâng cấp")
                    return@withLock false
                }
                val cold = automatic && synchronized(this) { coldEpoch != null }
                val resumeEpoch = synchronized(this) { if (cold) coldEpoch else closedEpoch }
                if (automatic && (previous == null || previous.durableConsent?.epoch != resumeEpoch ||
                    previous.resumeBlock != null || previous.pause != HeartbeatPause.WAITING_HOST ||
                    previous.pendingAttempt != null || previous.pendingArm != null || previous.currentEpochUnknown() ||
                    synchronized(this) { consentEpoch != resumeEpoch || disabledLocally || blockedLocally })) return@withLock false
                if (previous?.pause == HeartbeatPause.OFF_PENDING) {
                    publish(previous, "Không xác nhận được phiên cũ đã dừng, phiên bản này không tự khôi phục")
                    return@withLock false
                }
                if (owner.backend.callerQualificationRequired && store.unsettledOperation()) {
                    publish(previous, "Thao tác heartbeat cũ chưa kết thúc, không thể xác nhận lại hay bỏ qua thủ công")
                    return@withLock false
                }
                if (!current(owner, observedRevision)) {
                    publish(previous, "Phiên dịch vụ bảo vệ đã thay đổi, chưa có quyền tự động gửi")
                    return@withLock false
                }
                if (!owner.eligible()) {
                    publish(previous, "Chưa đủ điều kiện chạy (kiểm tra thực tế hoặc quyền ứng dụng hiện tại), chưa có quyền tự động gửi")
                    return@withLock false
                }
                onQualificationStarted?.invoke()
                val qualification = owner.backend.qualifyCaller(if (cold) previous?.callerIdentity else null)
                val caller = qualification.current
                val priorCaller = previous?.callerIdentity
                val sameBootGone = caller != null && priorCaller != null && caller.uid == priorCaller.uid &&
                    caller.kernelBootId == priorCaller.kernelBootId && caller != priorCaller &&
                    qualification.reason == GmsHeartbeatCallerReason.OLD_INSTANCE_GONE
                // BOOT_CHANGED comes only from the bounded real Binder-caller probe, whose
                // current process, user0, exclusive UID and boot survive the complete read.
                // A new boot ends old remote processes; pending/UNKNOWN/OFF barriers still block.
                val newBootGone = previous?.durableConsent?.version == 3 && caller != null && priorCaller != null &&
                    caller.uid == priorCaller.uid && caller.kernelBootId != priorCaller.kernelBootId &&
                    qualification.reason == GmsHeartbeatCallerReason.BOOT_CHANGED
                if (cold && !sameBootGone && !newBootGone) {
                    blockResume(requireNotNull(previous), if (qualification.reason == GmsHeartbeatCallerReason.BOOT_CHANGED)
                        HeartbeatResumeBlock.COLD_RECONSTRUCTION else HeartbeatResumeBlock.UNCERTAIN_OWNER)
                    return@withLock false
                }
                if (!cold && owner.backend.callerQualificationRequired &&
                    (qualification.reason != GmsHeartbeatCallerReason.CURRENT_ONLY || caller == null)) {
                    if (automatic && previous != null) blockResume(previous, HeartbeatResumeBlock.SECURITY_FAILURE)
                    else publish(previous, "Không xác minh được phiên chạy hiện tại của ứng dụng, chưa có quyền tự động gửi")
                    return@withLock false
                }
                if (!current(owner, observedRevision)) return@withLock false
                val digest = owner.backend.freshBindingDigest()
                if (!current(owner, observedRevision)) {
                    publish(previous, "Dịch vụ bảo vệ đã thay đổi, chưa tạo phiên tự động mới")
                    return@withLock false
                }
                if (digest == null) {
                    if (automatic && owner.backend.lastBindingRejection in setOf(GmsHeartbeatReason.IDENTITY_CHANGED,
                            GmsHeartbeatReason.CALLER_UNAVAILABLE, GmsHeartbeatReason.SHELL_UNAVAILABLE)) {
                        blockResume(requireNotNull(previous), if (owner.backend.lastBindingRejection == GmsHeartbeatReason.IDENTITY_CHANGED)
                            HeartbeatResumeBlock.IDENTITY_CHANGED else HeartbeatResumeBlock.SECURITY_FAILURE)
                        return@withLock false
                    }
                    val rejection = owner.backend.lastBindingRejection?.let { " (${it.name})" }.orEmpty()
                    publish(previous, "Không xác nhận được kết nối GMS hoặc nhận dạng bản cài$rejection, chưa có quyền tự động gửi")
                    return@withLock false
                }
                if (automatic && digest != previous?.durableConsent?.bindingDigest) {
                    blockResume(requireNotNull(previous), HeartbeatResumeBlock.IDENTITY_CHANGED)
                    return@withLock false
                }
                if (!owner.eligible() || !current(owner, observedRevision) ||
                    owner.backend.bundledEpochRequired && !owner.backend.bundleAuthorized(childEpoch)) {
                    publish(previous, "Phiên bảo vệ hoặc điều kiện chạy đã thay đổi sau khi kiểm tra GMS, chưa có quyền tự động gửi")
                    return@withLock false
                }
                prepared = if (automatic) store.prepareResume(requireNotNull(previous), requireNotNull(requireNotNull(previous).durableConsent).epoch, caller)
                    else store.prepareConfirmation(previous, digest, durable, caller, bundledEpoch)
                if (prepared == null) {
                    publish(previous, "Cấu hình heartbeat đã thay đổi hoặc chưa xác nhận lần dừng cũ, chưa có quyền tự động gửi")
                    return@withLock false
                }
                synchronized(this) { if (current(owner, observedRevision)) {
                    disabledLocally = false
                    if (!automatic) { consentEpoch = prepared.durableConsent?.epoch; blockedLocally = false; localBlock = null; resumeNotBefore = 0 }
                    if (!automatic) { closedEpoch = null; coldEpoch = null }
                } }
                if (!owner.eligible() || !current(owner, observedRevision) ||
                    owner.backend.bundledEpochRequired && !owner.backend.bundleAuthorized(prepared.durableConsent?.epoch)) {
                    if (automatic) prepared = store.abortUnarmedResume(prepared.generation) ?: prepared
                    publish(prepared, if (automatic) "Dịch vụ bảo vệ chưa đủ điều kiện, hoãn nối lại ít nhất 15 phút; chưa tạo phiên mới" else "Dịch vụ bảo vệ đã thay đổi, cần xác nhận lại")
                    return@withLock false
                }
                armOperation = UUID.randomUUID().toString()
                prepared = store.beginArm(prepared.generation, armOperation) ?: error("Arm intent root changed")
                if (!owner.eligible() || !current(owner, observedRevision) ||
                    owner.backend.bundledEpochRequired && !owner.backend.bundleAuthorized(prepared.durableConsent?.epoch)) {
                    // No IPC was invoked, but interrupted admission stays fail closed.
                    blockResume(prepared, HeartbeatResumeBlock.LEFTOVER_PENDING)
                    return@withLock false
                }
                armStarted = true
                synchronized(this) { closedEpoch = null; coldEpoch = null }
                val result = owner.backend.arm(prepared.generation, digest)
                val session = result.session
                if (session == null) {
                    // Timeout/transport uncertainty cannot be resolved by ordinary rebind/reconfirm.
                    val uncertain = result.reason in setOf(GmsAutoArmReason.TIMED_OUT, GmsAutoArmReason.BRIDGE_UNAVAILABLE,
                        GmsAutoArmReason.MALFORMED_RESPONSE)
                    synchronized(this) { uncertainArm = uncertain }
                    if (uncertain) blockResume(prepared, HeartbeatResumeBlock.UNCERTAIN_OWNER)
                    else if (automatic) {
                        // A refused automatic ARM is not a clean cold-resume root. Preserve that
                        // refusal independently of AtomicFile rollback before settling its marker.
                        when (result.reason) {
                            GmsAutoArmReason.BUSY, GmsAutoArmReason.NOT_ELIGIBLE -> store.persistHalt()
                            GmsAutoArmReason.IDENTITY_CHANGED -> blockResume(prepared, HeartbeatResumeBlock.IDENTITY_CHANGED)
                            else -> blockResume(prepared, HeartbeatResumeBlock.SECURITY_FAILURE)
                        }
                    }
                    val paused = if (uncertain) store.pause(prepared.generation, HeartbeatPause.OFF_PENDING)
                        else store.armRejected(prepared.generation)
                    if (!uncertain && paused != null) {
                        store.settleArm(paused, requireNotNull(armOperation))
                    }
                    publish(paused, if (uncertain) "Chờ xác nhận dừng: chưa rõ kết quả tạo phiên tự động, không thể nối lại để bỏ qua"
                        else "Chưa có quyền tự động gửi: ${result.reason}, cần xác nhận lại")
                    return@withLock false
                }
                val acquired = Armed(owner, session, observedRevision)
                synchronized(this) { retained = acquired }
                require(session.generation == prepared.generation && session.bindingDigest == digest && result.reason == GmsAutoArmReason.ARMED)
                if (!owner.eligible() || !current(owner, observedRevision)) {
                    publish(store.pause(prepared.generation, HeartbeatPause.OFF_PENDING), "Chờ xác nhận dừng: dịch vụ bảo vệ đã thay đổi")
                    queueStop(false, HeartbeatPause.HOST_LOST)
                    return@withLock false
                }
                val saved = store.armed(prepared.generation, session.id) ?: error("Heartbeat arm root changed")
                store.settleArm(saved, requireNotNull(armOperation))
                if (owner.backend.manualUnknownSerial != entry.third) {
                    val unknown = store.manualUnknown(saved.generation) ?: saved
                    blockResume(unknown, HeartbeatResumeBlock.UNKNOWN_RESULT)
                    synchronized(this) { closeLocal() }
                    queueStop(false, HeartbeatPause.UNKNOWN_RESULT, block = HeartbeatResumeBlock.UNKNOWN_RESULT)
                    return@withLock false
                }
                // Shared transport's successful ARM excludes any preceding manual call.
                // Until this exact outcome and snapshot/marker commit, halt guards a new policy3 consent.
                if (!automatic && saved.schemaVersion == 3) store.releaseExplicitConsent(saved)
                synchronized(this) {
                    if (!current(owner, observedRevision)) {
                        queueStop(false, HeartbeatPause.HOST_LOST)
                        return@withLock false
                    }
                    armed = acquired
                    publish(saved, "Đã xác nhận phiên hiện tại; yêu cầu đầu tiên sau ít nhất 15 phút, có thể trễ hơn khi máy ngủ")
                    launchSchedule(acquired)
                }
                true
            } catch (cancelled: CancellationException) {
                if (automatic && !armStarted) {
                    prepared?.let {
                        if (it.pendingArm != null) blockResume(it, HeartbeatResumeBlock.LEFTOVER_PENDING)
                        else store.abortUnarmedResume(it.generation)
                    }
                    throw cancelled // The clean host/OFF event that cancelled the child owns its stop/root.
                }
                synchronized(this) { if (armStarted && retained == null) uncertainArm = true; closeLocal() }
                queueStop(false, HeartbeatPause.RECONFIRM, block = if (armStarted) HeartbeatResumeBlock.UNCERTAIN_OWNER else null)
                throw cancelled
            } catch (_: Exception) {
                synchronized(this) { if (armStarted && retained == null) uncertainArm = true; closeLocal() }
                storageFailure()
                if (prepared != null) queueStop(false, HeartbeatPause.STORAGE_FAILURE, block = HeartbeatResumeBlock.STORAGE_FAILURE)
                false
            } finally { mutable.value = mutable.value.copy(busy = false) }
        }
    }

    fun manualHeartbeatChanged() { manual.trySend(Unit) }

    /** A manual event with unknown outcome also invalidates automatic authority, never target consent. */
    fun manualUnknown() {
        synchronized(this) {
            closeLocal()
            mutable.value = mutable.value.copy(lastStatus = GmsHeartbeatStatus.UNKNOWN, lastReason = null, paused = true,
                requiresConfirmation = true, detail = "Chưa rõ kết quả heartbeat thủ công, đã tạm dừng heartbeat tự động; không gửi lại yêu cầu cũ")
        }
        queueStop(false, HeartbeatPause.UNKNOWN_RESULT, manualUnknown = true, block = HeartbeatResumeBlock.UNKNOWN_RESULT)
    }

    private fun current(owner: HeartbeatHost, expectedRevision: Long): Boolean = synchronized(this) {
        !migrationPrepared && host === owner && revision == expectedRevision
    }
    private fun live(value: Armed): Boolean = synchronized(this) {
        armed === value && current(value.host, value.revision)
    }
    private fun closeLocal() {
        revision = Math.addExact(revision, 1)
        armed = null
        attemptPending = false
        schedule?.cancel(); schedule = null
        resumeJob?.cancel(); resumeJob = null
        resumeToken = Math.addExact(resumeToken, 1)
        mutable.value = mutable.value.copy(active = false)
    }

    private fun launchSchedule(value: Armed) {
        while (manual.tryReceive().isSuccess) { /* Prior manual history is covered by this confirmation deadline. */ }
        val deadline = HeartbeatDeadline().apply { reset(clock()) }
        schedule = scope.launch {
            var dispatched = false
            try {
                while (live(value)) {
                    val wasManual = wait(deadline.remaining(clock()), manual)
                    if (!live(value)) break
                    if (wasManual) { deadline.reset(clock()); continue }
                    if (deadline.remaining(clock()) > 0) continue
                    if (!value.host.eligible() || value.host.backend.bundledEpochRequired &&
                        !value.host.backend.bundleAuthorized(io.withLock { store.read()?.durableConsent?.epoch })) {
                        mutable.value = mutable.value.copy(detail = "Dịch vụ bảo vệ chưa đủ điều kiện chạy, kiểm tra lại sau ít nhất 15 phút; chưa gửi")
                        deadline.reset(clock())
                        continue
                    }
                    val attempt = UUID.randomUUID().toString()
                    synchronized(this@GmsAutoHeartbeatController) { if (live(value)) attemptPending = true }
                    val pending = io.withLock {
                        if (!live(value)) null else store.beginAttempt(value.session.generation, attempt)
                    }
                    if (pending == null) {
                        if (live(value)) error("Heartbeat pending admission no longer matches storage")
                        break
                    }
                    if (!live(value)) break
                    // Disk persistence can outlive the host evidence obtained before admission.
                    // Recheck after the pending commit, then repeat local lifetime admission.
                    val hostStillEligible = value.host.eligible()
                    if (!live(value)) break
                    if (!hostStillEligible) {
                        val unsent = GmsHeartbeatResult.notSent(1, GmsHeartbeatReason.CANCELLED)
                        val settled = io.withLock {
                            if (!live(value)) null else store.complete(value.session.generation, attempt, unsent)?.also {
                                store.settleAttempt(it, attempt, unsent)
                            }
                        }
                        if (settled == null) {
                            if (live(value)) error("Unsent heartbeat no longer matches pending storage")
                            break
                        }
                        publish(settled, "Điều kiện của dịch vụ bảo vệ đã thay đổi, lần này chưa gửi; kiểm tra lại sau ít nhất 15 phút")
                        synchronized(this@GmsAutoHeartbeatController) { attemptPending = false }
                        deadline.reset(clock())
                        continue
                    }
                    mutable.value = mutable.value.copy(busy = true, detail = "Đang xử lý yêu cầu; không có nghĩa là máy chủ đã trả lời hay tin nhắn sẽ về")
                    dispatched = true
                    val result = value.host.backend.request(value.session, requireNotNull(pending.pendingAttempt))
                    val saved = io.withLock {
                        if (!live(value)) null else store.complete(value.session.generation, attempt, result)?.also {
                            store.settleAttempt(it, attempt, result)
                        }
                    }
                    if (saved == null) {
                        if (live(value)) error("Heartbeat result no longer matches pending storage")
                        break
                    }
                    dispatched = false
                    synchronized(this@GmsAutoHeartbeatController) { attemptPending = false }
                    publish(saved, when (result.status) {
                        GmsHeartbeatStatus.NOT_SENT -> if (result.canRecheckBeforeDispatch())
                            "Lần trước chưa gửi, lát nữa sẽ tự xem lại" else "Lần trước chưa gửi (${result.reason})"
                        GmsHeartbeatStatus.REQUESTED -> "Đã gửi yêu cầu lần trước; chưa kiểm chứng phản hồi ACK hay hiệu quả với thông báo"
                        GmsHeartbeatStatus.UNKNOWN -> "Chưa rõ kết quả lần trước, đã tạm dừng; không tự thử lại, cần xác nhận lại"
                    })
                    if (heartbeatResultNeedsConfirmation(result)) {
                        synchronized(this@GmsAutoHeartbeatController) { if (live(value)) closeLocal() }
                        queueStop(false, if (result.status == GmsHeartbeatStatus.UNKNOWN) HeartbeatPause.UNKNOWN_RESULT else HeartbeatPause.RECONFIRM,
                            block = if (result.status == GmsHeartbeatStatus.UNKNOWN) HeartbeatResumeBlock.UNKNOWN_RESULT
                                else if (result.reason == GmsHeartbeatReason.IDENTITY_CHANGED) HeartbeatResumeBlock.IDENTITY_CHANGED else HeartbeatResumeBlock.SECURITY_FAILURE)
                        break
                    }
                    deadline.reset(clock(), result)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                synchronized(this@GmsAutoHeartbeatController) { closeLocal() }
                storageFailure()
                if (dispatched) mutable.value = mutable.value.copy(lastStatus = GmsHeartbeatStatus.UNKNOWN, lastReason = null,
                    detail = "Không lưu được kết quả heartbeat, đã tạm dừng; không gửi lại yêu cầu cũ, cần xác nhận lại")
                queueStop(false, HeartbeatPause.STORAGE_FAILURE, block = HeartbeatResumeBlock.STORAGE_FAILURE)
            } finally {
                synchronized(this@GmsAutoHeartbeatController) { if (armed === value || retained === value) attemptPending = false }
                mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    private fun blockResume(value: HeartbeatSnapshot, reason: HeartbeatResumeBlock) {
        synchronized(this) { blockedLocally = true; localBlock = localBlock ?: reason; closedEpoch = null; coldEpoch = null }
        val saved = store.block(value.generation, reason) ?: value
        publish(saved, "Đã chặn nối lại (${reason.name}), cần bạn xác nhận lại; không gửi lại yêu cầu cũ")
    }

    private fun queueStop(disablePreference: Boolean, reason: HeartbeatPause, manualUnknown: Boolean = false,
        block: HeartbeatResumeBlock? = null) {
        val stopRevision = synchronized(this) {
            if (block != null) { blockedLocally = true; localBlock = localBlock ?: block }
            if (block != null || disablePreference) { closedEpoch = null; coldEpoch = null }
            revision
        }
        scope.launch { stopRemote(disablePreference, reason, manualUnknown, block, stopRevision) }
    }

    private suspend fun stopRemote(disablePreference: Boolean, reason: HeartbeatPause, manualUnknown: Boolean,
        block: HeartbeatResumeBlock?, stopRevision: Long) {
        io.withLock {
            if (synchronized(this) { revision != stopRevision }) return@withLock
            val remote = synchronized(this) { retained }
            val unknown = synchronized(this) { uncertainArm }
            val effectiveDisable = disablePreference || synchronized(this) { disabledLocally }
            val effectiveBlock = block ?: synchronized(this) { localBlock }
            var saved: HeartbeatSnapshot? = null
            try {
                if (effectiveDisable || effectiveBlock != null) store.persistHalt()
                var old = store.read()
                if (manualUnknown && old != null) old = store.manualUnknown(old.generation) ?: old
                if (effectiveBlock != null && old != null) old = store.block(old.generation, effectiveBlock) ?: old
                val pending = remote != null || unknown || old?.pause == HeartbeatPause.OFF_PENDING
                val alreadyWaiting = !pending && reason == HeartbeatPause.HOST_LOST && old?.pause == HeartbeatPause.WAITING_HOST &&
                    old?.durableConsent?.epoch == synchronized(this) { coldEpoch ?: closedEpoch } && effectiveBlock == null
                saved = if (effectiveDisable) store.off(pending)
                else old?.let { store.pause(it.generation, if (pending) HeartbeatPause.OFF_PENDING else if (alreadyWaiting) HeartbeatPause.WAITING_HOST else reason) }
                publish(saved, if (saved == null) mutable.value.detail else if (pending && remote == null) "Không xác nhận được phiên cũ đã dừng, phiên bản này không tự khôi phục; yêu cầu đã được duyệt có thể vẫn có hiệu lực"
                    else if (pending) "Chờ xác nhận dừng; yêu cầu đã được duyệt có thể vẫn có hiệu lực"
                    else if (effectiveDisable) "Đã tắt heartbeat định kỳ; không thể rút lại yêu cầu đã gửi"
                    else if (alreadyWaiting) "Chờ dịch vụ bảo vệ chạy lại; đủ điều kiện rồi sẽ chờ lại ít nhất 15 phút"
                    else "Đã tạm dừng heartbeat định kỳ, cần xác nhận lại")
            } catch (_: Exception) { storageFailure() }
            val confirmed = remote != null && runCatching { remote.host.backend.revoke(remote.session) }.getOrDefault(false)
            if (synchronized(this) { revision != stopRevision }) return@withLock
            if (confirmed) {
                synchronized(this) { if (retained === remote) retained = null }
                // A later OFF/host loss owns any further persistence; a late ACK cannot change its root.
                try {
                    saved?.let { saved = store.acknowledgeStop(it.generation, clean = !effectiveDisable && reason == HeartbeatPause.HOST_LOST && effectiveBlock == null) ?: saved }
                    synchronized(this) {
                        val consent = saved?.durableConsent
                        if (saved?.pause == HeartbeatPause.WAITING_HOST && !disabledLocally && !blockedLocally &&
                            consent != null && consent.epoch == consentEpoch) closedEpoch = consent.epoch
                    }
                    if (saved != null) publish(saved, if (effectiveDisable) "Đã tắt heartbeat định kỳ; không thể rút lại yêu cầu đã gửi"
                        else if (saved?.pause == HeartbeatPause.WAITING_HOST) "Đã xác nhận phiên cũ dừng, chờ dịch vụ bảo vệ đủ điều kiện để nối lại; sau đó chờ lại ít nhất 15 phút"
                        else "Đã tạm dừng heartbeat định kỳ, cần xác nhận lại; không thể rút lại yêu cầu đã gửi")
                    synchronized(this) { host?.id }?.let(::hostEligible)
                } catch (_: Exception) { storageFailure() }
            } else if (remote != null || unknown) {
                mutable.value = mutable.value.copy(active = false, paused = true, stopPending = true,
                    requiresConfirmation = true, detail = if (remote == null) "Không xác nhận được phiên cũ đã dừng, phiên bản này không tự khôi phục"
                        else "Chờ xác nhận dừng: chưa xác nhận đã thu hồi quyền, không thể nối lại để bỏ qua")
            }
        }
    }

    private fun publish(value: HeartbeatSnapshot?, detail: String) {
        val active = synchronized(this) { armed != null && !disabledLocally } && value?.pause == null
        val configured = synchronized(this) { !disabledLocally } && value?.configured == true
        val resumeAuthorized = synchronized(this) { !disabledLocally && !blockedLocally && consentEpoch != null && consentEpoch == value?.durableConsent?.epoch } && value?.resumeBlock == null
        val waiting = resumeAuthorized && value?.pause == HeartbeatPause.WAITING_HOST
        mutable.value = GmsAutoHeartbeatUiState(configured = configured,
            active = active,
            paused = value?.pause != null, detail = detail,
            requiresConfirmation = !waiting && (configured && !active || value?.pause != null),
            stopPending = value?.pause == HeartbeatPause.OFF_PENDING, lastStatus = value?.lastStatus,
            lastReason = value?.lastReason,
            durableConsent = value?.durableConsent != null, consentVersion = value?.durableConsent?.version,
            resumeAuthorized = resumeAuthorized,
            waitingForHost = waiting, resumeBlocked = value?.resumeBlock != null || synchronized(this) { blockedLocally },
            manualBlocked = value?.schemaVersion == 3 && value.durableConsent != null || value?.pause == HeartbeatPause.OFF_PENDING ||
                runCatching { store.unsettledOperation() }.getOrDefault(true) ||
                synchronized(this) { retained != null || uncertainArm })
    }
    private fun storageFailure() {
        synchronized(this) { blockedLocally = true; localBlock = localBlock ?: HeartbeatResumeBlock.STORAGE_FAILURE; closedEpoch = null; coldEpoch = null }
        // Best effort independent barrier; failure remains blocked locally and is never called success.
        runCatching { store.persistHalt() }
        mutable.value = mutable.value.copy(active = false, busy = false, paused = true,
            requiresConfirmation = true, resumeAuthorized = false, resumeBlocked = true, waitingForHost = false, manualBlocked = true,
            detail = "Không xác nhận hoặc lưu được bản ghi heartbeat, đã tạm dừng; ứng dụng đã chọn không đổi")
    }
}
