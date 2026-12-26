package io.github.originosfcmguardian.privileged

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

class ShizukuRuntime(
    private val context: Context,
    val executor: ShizukuExecutor = ShizukuExecutor(context),
) : AutoCloseable {
    private val started = AtomicBoolean(false)
    private val _status = MutableStateFlow(
        ShizukuStatusSnapshot(ShizukuStatus.ERROR, "Đang đọc trạng thái Shizuku"),
    )
    val status: StateFlow<ShizukuStatusSnapshot> = _status.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        executor.invalidate()
        refresh()
    }
    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != PERMISSION_REQUEST_CODE) return@OnRequestPermissionResultListener
            if (grantResult != PackageManager.PERMISSION_GRANTED) {
                executor.cleanupBestEffort()
            }
            refresh()
            if (grantResult != PackageManager.PERMISSION_GRANTED && _status.value.status == ShizukuStatus.PERMISSION_REQUIRED) {
                _status.value = _status.value.copy(detail = if (_status.value.authorizationBlocked)
                    "Quyền Shizuku bị từ chối, hãy mở Shizuku để cấp quyền cho Guardian."
                    else "Chưa được cấp quyền Shizuku; khi cần hãy bấm Cấp quyền Shizuku lần nữa.")
            }
        }

    fun start(openObservationSession: Boolean = true) {
        if (!started.compareAndSet(false, true)) return
        if (openObservationSession) executor.openSession()
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refresh()
    }

    fun refresh() {
        val installed = isManagerInstalled()
        val snapshot = runCatching {
            val binderAlive = Shizuku.pingBinder()
            val serverUid = if (binderAlive) Shizuku.getUid() else null
            val granted = binderAlive &&
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            val state = classifyShizukuStatus(installed, binderAlive, serverUid, granted)
            val blocked = state == ShizukuStatus.PERMISSION_REQUIRED && Shizuku.shouldShowRequestPermissionRationale()
            ShizukuStatusSnapshot(state, if (blocked) "Hãy mở Shizuku để cấp quyền cho Guardian." else state.detail(serverUid), blocked)
        }.getOrElse {
            ShizukuStatusSnapshot(
                ShizukuStatus.ERROR,
                "Đọc trạng thái Shizuku bị lỗi, hãy làm mới hoặc mở Shizuku.",
            )
        }
        _status.value = snapshot
    }

    fun requestOrOpen() {
        refresh() // Use live binder/permission/rationale, not the last rendered state.
        when (shizukuUserAction(_status.value)) {
            ShizukuUserAction.REQUEST_PERMISSION -> runCatching {
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            }.onFailure {
                _status.value = ShizukuStatusSnapshot(ShizukuStatus.ERROR,
                    "Yêu cầu cấp quyền Shizuku chưa hoàn tất, hãy làm mới hoặc mở Shizuku.")
            }
            ShizukuUserAction.OPEN_MANAGER -> openManager()
            ShizukuUserAction.DOWNLOAD -> openShizukuDownloadPage()
            ShizukuUserAction.REFRESH -> Unit
        }
    }

    fun openManager() {
        if (!isManagerInstalled()) { openShizukuDownloadPage(); return }
        runCatching { openShizukuManager() }.onFailure {
            _status.value = ShizukuStatusSnapshot(ShizukuStatus.ERROR, "Không mở được Shizuku, hãy mở từ màn hình chính.")
        }
    }

    override fun close() {
        if (!started.compareAndSet(true, false)) return
        executor.closePermanently()
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
    }

    private fun isManagerInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    }.getOrDefault(false)

    private fun openShizukuManager() {
        val intent = context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else _status.value = ShizukuStatusSnapshot(ShizukuStatus.ERROR, "Không mở được Shizuku, hãy mở từ màn hình chính.")
    }

    private fun openShizukuDownloadPage() {
        val intent = Intent(Intent.ACTION_VIEW, SHIZUKU_DOWNLOAD_URL.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun ShizukuStatus.detail(serverUid: Int?): String = when (this) {
        ShizukuStatus.NOT_INSTALLED -> "Chưa cài; có thể mở trang tải Shizuku chính thức"
        ShizukuStatus.NOT_RUNNING -> "Đã cài nhưng chưa khởi động dịch vụ"
        ShizukuStatus.PERMISSION_REQUIRED -> "Dịch vụ đã chạy, chờ cấp quyền cho Guardian"
        ShizukuStatus.READY_SHELL -> "Đã kết nối shell (UID 2000)"
        ShizukuStatus.READY_ROOT -> "Phát hiện chế độ Root (UID 0); ứng dụng này không dùng Root"
        ShizukuStatus.ERROR -> "Kiểu chạy của dịch vụ bất thường (UID ${serverUid ?: "chưa rõ"})"
    }

    private companion object {
        const val PERMISSION_REQUEST_CODE = 41_730
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        const val SHIZUKU_DOWNLOAD_URL = "https://shizuku.rikka.app/download/"
    }
}
