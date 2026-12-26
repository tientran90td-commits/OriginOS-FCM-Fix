package io.github.originosfcmguardian.fcmprotection

import android.content.Context
import android.os.SystemClock
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionGrant
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionRuntime
import io.github.originosfcmguardian.core.gms.*
import io.github.originosfcmguardian.daemon.DaemonAppRuntime
import io.github.originosfcmguardian.daemon.DaemonAdoptionStage
import io.github.originosfcmguardian.fcmrecovery.FcmRecoveryRuntime
import io.github.originosfcmguardian.fcmrecovery.FcmRecoveryEventAction
import io.github.originosfcmguardian.fcmrecovery.FcmRecoveryPreparation
import io.github.originosfcmguardian.gmsheartbeat.*
import io.github.originosfcmguardian.privileged.ShizukuExecutor
import io.github.originosfcmguardian.pushactivation.PushActivationRuntime
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

enum class FcmProtectionIssue(val detail: String) {
    STORAGE("Tạm thời không đọc được bản ghi bảo vệ. Nếu vẫn bị, hãy xuất báo cáo chẩn đoán."),
    SETUP_INCOMPLETE("Thiết lập bảo vệ FCM chưa đầy đủ, vẫn giữ công tắc như cũ."),
    GOOGLE_IDENTITY("Dịch vụ Google Play hoặc trạng thái khởi động máy đã thay đổi, đang kiểm tra quyền đã cấp."),
    MAINTENANCE_PENDING("Kết quả heartbeat lần trước đang chờ kiểm tra. Sẽ không gửi lại trước khi kiểm tra xong."),
    MAINTENANCE_BLOCKED("Đã tạm dừng duy trì heartbeat, chờ đủ điều kiện chạy.")
}
enum class FcmMaintenanceState { WAITING_CONNECTED, ACTIVE, WAITING_HOST, RECONFIRM, STOP_PENDING, OFF }
enum class FcmProtectionConfirmationFailure(val detail: String) {
    HOST_UNAVAILABLE("Chưa bật: dịch vụ bảo vệ chưa sẵn sàng, hãy thử lại sau."),
    BUSY("Lần này chưa bật: lần đọc trước hoặc việc dừng duy trì vẫn đang xử lý, hãy thử lại sau."),
    STOP_PENDING("Lần này chưa bật: chưa xác nhận phiên cũ đã dừng, không thể bỏ qua."),
    READ_UNAVAILABLE("Lần này chưa bật: chưa đọc đủ thông tin dịch vụ, hãy thử lại sau."),
    NOT_QUALIFIED("Lần này chưa bật: phiên bản GMS, nhận dạng bản cài hoặc trạng thái dịch vụ chưa đạt kiểm tra."),
    SHELL_UNAVAILABLE("Lần này chưa bật: Shizuku shell chưa sẵn sàng."),
    NETWORK_UNAVAILABLE("Lần này chưa bật: chưa xác nhận được mạng dùng được, hãy thử lại sau."),
    HOST_CHANGED("Lần này chưa bật: dịch vụ bảo vệ hoặc trạng thái tắt đã thay đổi, chưa có quyền thực hiện mới.")
}
internal fun fcmPreparationFailure(value: FcmRecoveryPreparation) = when (value) {
    FcmRecoveryPreparation.HOST_UNAVAILABLE -> FcmProtectionConfirmationFailure.HOST_UNAVAILABLE
    FcmRecoveryPreparation.SHELL_UNAVAILABLE -> FcmProtectionConfirmationFailure.SHELL_UNAVAILABLE
    FcmRecoveryPreparation.NETWORK_UNAVAILABLE -> FcmProtectionConfirmationFailure.NETWORK_UNAVAILABLE
    FcmRecoveryPreparation.READ_IN_PROGRESS -> FcmProtectionConfirmationFailure.BUSY
    FcmRecoveryPreparation.NOT_QUALIFIED -> FcmProtectionConfirmationFailure.NOT_QUALIFIED
    else -> null // READY is success; STORAGE_FAILURE remains mandatory fail-closed, not a prerequisite decline.
}
data class FcmProtectionUiState(val configured: Boolean = false, val busy: Boolean = false,
    val storageBlocked: Boolean = false, val requiresConfirmation: Boolean = false,
    val maintenance: FcmMaintenanceState = FcmMaintenanceState.OFF, val recoveryReady: Boolean = false,
    val detail: String = "Chưa bật; các quyền riêng lẻ cũ không tự nâng cấp.", val latestObservation: GmsConnectionObservation? = null,
    val confirmationFailure: FcmProtectionConfirmationFailure? = null,
    val initialReadFailure: FcmInitialReadFailure? = null, val issue: FcmProtectionIssue? = null)

/** One bundled owner, existing host/polls only. Branch engines retain their original uncertainty barriers. */
object FcmProtectionRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Mutex()
    private val live = AtomicBoolean(false)
    private val revision = FcmProtectionCommitFence(this)
    private val mutable = MutableStateFlow(FcmProtectionUiState())
    val state = mutable.asStateFlow()
    @Volatile private var consent = FcmProtectionConsent()
    @Volatile private var host: AutomaticProtectionGrant? = null
    private val readiness = FcmProtectionHostReadiness()
    @Volatile private var confirmationFailure: FcmProtectionConfirmationFailure? = null
    private var app: Context? = null
    private var store: FcmProtectionStore? = null
    private var activation: Job? = null
    private var initialized = false
    @Volatile private var migrationPrepared = false

    @Synchronized internal fun publishDaemonState(value: FcmProtectionUiState) {
        mutable.update { value.copy(initialReadFailure = it.initialReadFailure) }
    }

    @Synchronized internal fun prepareForDaemonMigration() {
        migrationPrepared = true
        live.set(false); readiness.invalidate(); revision.incrementAndGet(); activation?.cancel()
        FcmRecoveryRuntime.prepareForDaemonMigration()
        GmsAutoHeartbeatRuntime.prepareForDaemonMigration()
    }

    internal suspend fun awaitDaemonMigrationDrain(context: Context,
        stage: (DaemonAdoptionStage) -> Unit = {}) : Boolean {
        // Cancelled children are joined through their actual finally blocks before snapshot export.
        scope.coroutineContext[Job]?.children?.toList()?.forEach { it.cancel() }
        scope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() }
        io.withLock { }
        stage(DaemonAdoptionStage.DRAIN_FCM)
        if (!FcmRecoveryRuntime.awaitDaemonMigrationDrain(context)) return false
        stage(DaemonAdoptionStage.DRAIN_ENDPOINTS)
        ShizukuExecutor.awaitDaemonMigrationClientDrain()
        stage(DaemonAdoptionStage.DRAIN_HEARTBEAT)
        return GmsAutoHeartbeatRuntime.awaitDaemonMigrationDrain(context)
    }

    @Synchronized fun initialize(context: Context) {
        if (migrationPrepared || !AutomaticProtectionRuntime.localExecutionAllowed(context)) return
        if (initialized) return
        initialized = true; app = context.applicationContext
        val storage = FcmProtectionStore(AtomicFcmProtectionStorage(context.applicationContext)); store = storage
        FcmRecoveryRuntime.bundledAdmission = { sample -> admission(sample, true) }
        GmsAutoHeartbeatRuntime.bundledAdmission = { sample -> admission(sample, false) }
        GmsAutoHeartbeatRuntime.bundledEpochAdmission = { epoch -> admission(null, false) && consent.epoch == epoch }
        runCatching { storage.read() }.onSuccess { consent = it; live.set(it.configured) }.onFailure { blocked() }
        FcmRecoveryRuntime.initialize(context); GmsAutoHeartbeatRuntime.initialize(context)
        if (!consent.configured) {
            // Execution migration only: retain historical events/episode/pending/UNKNOWN records.
            FcmRecoveryRuntime.disable(context); GmsAutoHeartbeatRuntime.disable(context)
        }
        scope.launch { FcmRecoveryRuntime.latestObservation.collect { observation ->
            if (observation != null) {
                mutable.update { it.copy(latestObservation = observation) }
                refresh(); provisionIfConnected(observation)
            }
        } }
        scope.launch { GmsAutoHeartbeatRuntime.state.collect { refresh() } }
        scope.launch { FcmRecoveryRuntime.state.collect { refresh() } }
        refresh()
    }
    private fun ready(): Boolean = host?.let { grant -> readiness.eligible && AutomaticProtectionRuntime.authorized(grant) &&
        AutomaticProtectionRuntime.isActuallyProtecting() && AutomaticProtectionRuntime.consentsAuthorized(grant) } == true
    private fun admission(sample: GmsConnectionObservation.Sample?, recovery: Boolean): Boolean {
        if (migrationPrepared || !live.get() || !ready() || mutable.value.storageBlocked) return false
        val current = runCatching { store?.read() }.getOrNull() ?: return false
        return current.epoch == consent.epoch && current.admits(sample, recovery)
    }
    private fun refresh() {
        if (migrationPrepared) return
        val failure = confirmationFailure
        val heartbeat = GmsAutoHeartbeatRuntime.state.value
        val recovery = FcmRecoveryRuntime.state.value
        val sample = mutable.value.latestObservation as? GmsConnectionObservation.Sample
        val recoveryReady = consent.configured && consent.recoveryPrepared && ready() && !recovery.storageBlocked &&
            sample?.let { it.isFresh(SystemClock.elapsedRealtime()) && consent.accepts(it, true) } == true &&
            recovery.events.lastOrNull { it.action in setOf(FcmRecoveryEventAction.OBSERVATION, FcmRecoveryEventAction.READBACK) }?.eligible == true
        val maintenance = when {
            heartbeat.stopPending -> FcmMaintenanceState.STOP_PENDING
            !consent.configured -> FcmMaintenanceState.OFF
            heartbeat.resumeBlocked || heartbeat.requiresConfirmation && heartbeat.configured -> FcmMaintenanceState.RECONFIRM
            heartbeat.active -> FcmMaintenanceState.ACTIVE
            !ready() -> FcmMaintenanceState.WAITING_HOST
            else -> FcmMaintenanceState.WAITING_CONNECTED
        }
        val issue = when {
            !consent.configured -> null
            !consent.recoveryPrepared -> FcmProtectionIssue.SETUP_INCOMPLETE
            maintenance == FcmMaintenanceState.RECONFIRM -> FcmProtectionIssue.MAINTENANCE_BLOCKED
            sample != null && !consent.accepts(sample, true) -> FcmProtectionIssue.GOOGLE_IDENTITY
            else -> null
        }
        mutable.update { current -> current.copy(configured = consent.configured, maintenance = maintenance,
            recoveryReady = recoveryReady, requiresConfirmation = issue != null, confirmationFailure = failure, issue = issue,
            detail = when {
                current.storageBlocked -> "Không xác nhận được bản ghi quyền, đã tạm dừng bảo vệ FCM."
                failure != null -> failure.detail
                !consent.configured -> "Chưa bật; cần xác nhận chung một lần mới, quyền cũ không tự nâng cấp."
                maintenance == FcmMaintenanceState.STOP_PENDING -> "Đang chờ xác nhận phiên cũ đã dừng, không thể bỏ qua hay gửi lại."
                issue != null -> issue.detail
                !ready() -> "Đã lưu quyền chung; chờ tự động bảo vệ và Shizuku sẵn sàng."
                maintenance == FcmMaintenanceState.ACTIVE -> "Đang duy trì kết nối FCM."
                else -> "Đang bảo vệ, chờ kết nối FCM."
            }) }
    }
    private fun blocked() {
        if (migrationPrepared) return
        live.set(false); revision.incrementAndGet()
        runCatching { store?.disable()?.let { consent = it } }
        app?.let { FcmRecoveryRuntime.disable(it); GmsAutoHeartbeatRuntime.disable(it) }
        mutable.update { it.copy(storageBlocked = true, busy = false, detail = "Không lưu được quyền chung một cách an toàn, đã tạm dừng.") }
    }
    @Synchronized internal fun attachHost(context: Context, grant: AutomaticProtectionGrant) {
        if (migrationPrepared || !AutomaticProtectionRuntime.localExecutionAllowed(context)) return
        initialize(context); masterOff(); host = grant
        readiness.attach(grant.id)
        GmsAutoHeartbeatRuntime.attachHost(context, grant); FcmRecoveryRuntime.attachHost(context, grant)
        live.set(consent.configured && !mutable.value.storageBlocked); refresh()
    }
    @Synchronized internal fun hostEligible(id: String) {
        if (migrationPrepared) return
        if (host?.id != id) return
        readiness.poll(id, { FcmRecoveryRuntime.updateHostReadiness(id) },
            { GmsAutoHeartbeatRuntime.updateHostReadiness(id) }, { consent.configured && live.get() }) {
            FcmRecoveryRuntime.hostEligible(id); GmsAutoHeartbeatRuntime.hostEligible(id)
            mutable.value.latestObservation?.let(::provisionIfConnected)
        }
        refresh()
    }
    @Synchronized internal fun hostEnded(id: String) {
        if (migrationPrepared) return
        if (host?.id != id) return
        readiness.end(id); revision.incrementAndGet(); activation?.cancel()
        FcmRecoveryRuntime.hostEnded(id); GmsAutoHeartbeatRuntime.hostEnded(id); host = null; refresh()
    }
    @Synchronized internal fun privilegeLost(id: String) {
        if (migrationPrepared) return
        if (host?.id != id) return
        readiness.invalidate(); revision.incrementAndGet(); activation?.cancel()
        FcmRecoveryRuntime.privilegeLost(id); GmsAutoHeartbeatRuntime.privilegeLost(id); refresh()
    }
    @Synchronized internal fun securityLost(id: String) {
        privilegeLost(id); GmsAutoHeartbeatRuntime.securityLost(id)
    }
    @Synchronized internal fun masterOff(expectedHostId: String? = null) {
        if (migrationPrepared || expectedHostId != null && host?.id != expectedHostId) return
        readiness.invalidate(); revision.incrementAndGet(); activation?.cancel()
        FcmRecoveryRuntime.masterOff(); host?.id?.let(GmsAutoHeartbeatRuntime::hostEnded)
        refresh()
    }
    fun disable(context: Context) {
        PushActivationRuntime.cancelExplicit(context)
        if (migrationPrepared || !AutomaticProtectionRuntime.localExecutionAllowed(context)) {
            DaemonAppRuntime.disableFcm(context)
            return
        }
        val forward = synchronized(this) {
            if (migrationPrepared || DaemonAppRuntime.remoteOwnershipClaimed()) true else {
                disableLocal(context)
                false
            }
        }
        // May persist an OFF before waiting for migration; no old FCM monitor is held here.
        if (forward) DaemonAppRuntime.disableFcm(context)
    }
    /** Existing local transaction only; caller owns the FCM monitor and checked the handoff latch. */
    private fun disableLocal(context: Context) {
        initialize(context)
        confirmationFailure = null
        live.set(false); revision.incrementAndGet(); activation?.cancel()
        // Durable bundled OFF precedes any success display, independent of async branch teardown.
        runCatching { consent = checkNotNull(store).disable() }.onFailure { blocked() }
        FcmRecoveryRuntime.disable(context); GmsAutoHeartbeatRuntime.disable(context); refresh()
    }
    suspend fun confirm(context: Context, beforeAuthorityWrite: () -> Unit = {}): Boolean = io.withLock {
        if (migrationPrepared || !AutomaticProtectionRuntime.localExecutionAllowed(context)) return@withLock false
        initialize(context)
        var parentCommitted = false
        var writingAuthority = false
        fun decline(reason: FcmProtectionConfirmationFailure): Boolean {
            if (migrationPrepared) return false
            if (parentCommitted) synchronized(this) {
                // Internal rollback is not a new user OFF and must not forward under the IO mutex.
                if (!migrationPrepared && !DaemonAppRuntime.remoteOwnershipClaimed()) disableLocal(context)
            }
            confirmationFailure = reason; refresh(); return false
        }
        confirmationFailure = null
        if (!ready()) return@withLock decline(FcmProtectionConfirmationFailure.HOST_UNAVAILABLE)
        if (GmsAutoHeartbeatRuntime.state.value.stopPending) return@withLock decline(FcmProtectionConfirmationFailure.STOP_PENDING)
        if (mutable.value.busy || GmsAutoHeartbeatRuntime.state.value.busy) return@withLock decline(FcmProtectionConfirmationFailure.BUSY)
        val captured = revision.get(); mutable.update { it.copy(busy = true) }
        try {
            val observation = readInitialFcmConnection(SystemClock::elapsedRealtime,
                failure = { failure -> mutable.update { it.copy(initialReadFailure = failure) } }) { stage ->
                val remote = ShizukuExecutor(context.applicationContext); remote.openSession()
                try { remote.readGmsConnection(stage) } finally { remote.retireObservationSession() }
            }
            val sample = observation as? GmsConnectionObservation.Sample ?: return@withLock decline(FcmProtectionConfirmationFailure.READ_UNAVAILABLE)
            mutable.update { it.copy(initialReadFailure = null) }
            if (captured != revision.get() || !ready()) return@withLock decline(FcmProtectionConfirmationFailure.HOST_CHANGED)
            if (!FcmRecoveryPolicy.qualified(sample, SystemClock.elapsedRealtime()))
                return@withLock decline(FcmProtectionConfirmationFailure.NOT_QUALIFIED)
            beforeAuthorityWrite()
            writingAuthority = true
            val committed = revision.commit(captured, ::ready) {
                live.set(false)
                GmsAutoHeartbeatRuntime.disable(context)
                consent = checkNotNull(store).confirm(sample)
            }
            writingAuthority = false
            if (!committed) return@withLock decline(FcmProtectionConfirmationFailure.HOST_CHANGED)
            parentCommitted = true
            // Cold crash before this second commit leaves recovery gated OFF and requires explicit reconfirmation.
            val preparation = FcmRecoveryRuntime.prepareBundled(context, sample)
            if (preparation == FcmRecoveryPreparation.STORAGE_FAILURE) { blocked(); return@withLock false }
            if (preparation != FcmRecoveryPreparation.READY) return@withLock decline(checkNotNull(fcmPreparationFailure(preparation)))
            writingAuthority = true
            val prepared = revision.commit(captured, ::ready) {
                consent = checkNotNull(store).recoveryPrepared(checkNotNull(consent.epoch)); live.set(true)
            }
            writingAuthority = false
            if (!prepared) return@withLock decline(FcmProtectionConfirmationFailure.HOST_CHANGED)
            mutable.update { it.copy(latestObservation = sample, storageBlocked = false) }
            refresh(); provisionIfConnected(sample); true
        } catch (_: Throwable) {
            if (writingAuthority) { blocked(); false }
            else decline(if (captured != revision.get()) FcmProtectionConfirmationFailure.HOST_CHANGED
                else FcmProtectionConfirmationFailure.READ_UNAVAILABLE)
        }
        finally { mutable.update { it.copy(busy = false) }; refresh() }
    }
    @Synchronized private fun provisionIfConnected(observation: GmsConnectionObservation) {
        if (migrationPrepared) return
        val sample = observation as? GmsConnectionObservation.Sample ?: return
        if (!admission(sample, false) || !FcmRecoveryPolicy.reportedConnected(sample, SystemClock.elapsedRealtime()) ||
            activation?.isCompleted == false || GmsAutoHeartbeatRuntime.state.value.busy) return
        val epoch = consent.epoch ?: return; val captured = revision.get()
        activation = scope.launch { io.withLock {
            if (captured != revision.get() || !admission(sample, false)) return@withLock
            GmsAutoHeartbeatRuntime.provisionBundled(checkNotNull(app), epoch)
            refresh()
        } }
    }
}
