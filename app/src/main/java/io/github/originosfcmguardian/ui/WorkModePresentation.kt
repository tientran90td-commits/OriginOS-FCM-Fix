package io.github.originosfcmguardian.ui

import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.privileged.ShizukuStatusSnapshot
import io.github.originosfcmguardian.privileged.ShizukuUserAction
import io.github.originosfcmguardian.privileged.shizukuUserAction

internal const val CURRENT_RECOVERY_BACKEND_LABEL = "Shizuku"
internal const val SHIZUKU_REBOOT_NOTICE = "Sau khi khởi động lại máy, hãy khởi động lại Shizuku."

internal data class ShizukuWorkModePresentation(val statusLabel: String, val summary: String,
    val actionLabel: String?, val showOpenManager: Boolean)

internal fun shizukuWorkModePresentation(snapshot: ShizukuStatusSnapshot): ShizukuWorkModePresentation {
    val action = shizukuUserAction(snapshot)
    val status = snapshot.status
    return ShizukuWorkModePresentation(
        statusLabel = when (status) {
            ShizukuStatus.NOT_INSTALLED -> "Chưa cài"
            ShizukuStatus.NOT_RUNNING -> "Chưa khởi động"
            ShizukuStatus.PERMISSION_REQUIRED -> "Chờ cấp quyền"
            ShizukuStatus.READY_SHELL -> "Sẵn sàng"
            ShizukuStatus.READY_ROOT -> "Kiểu khởi động không được hỗ trợ"
            ShizukuStatus.ERROR -> "Trạng thái bất thường"
        },
        summary = when (status) {
            ShizukuStatus.NOT_INSTALLED -> "Cài và khởi động Shizuku, rồi cấp quyền cho Guardian."
            ShizukuStatus.NOT_RUNNING -> "Khởi động Shizuku xong, quay lại cấp quyền cho Guardian."
            ShizukuStatus.PERMISSION_REQUIRED -> if (action == ShizukuUserAction.OPEN_MANAGER)
                "Hãy cho phép Guardian trong Shizuku." else "Hãy cấp quyền cho Guardian dùng Shizuku."
            ShizukuStatus.READY_SHELL -> ""
            ShizukuStatus.READY_ROOT -> "Hãy chuyển sang khởi động không Root trong Shizuku."
            ShizukuStatus.ERROR -> "Hãy làm mới trạng thái hoặc mở Shizuku để kiểm tra."
        },
        actionLabel = if (status == ShizukuStatus.READY_SHELL) null else when (action) {
            ShizukuUserAction.DOWNLOAD -> "Tải Shizuku"
            ShizukuUserAction.OPEN_MANAGER -> "Mở Shizuku"
            ShizukuUserAction.REQUEST_PERMISSION -> "Cấp quyền Shizuku"
            ShizukuUserAction.REFRESH -> null
        },
        showOpenManager = action == ShizukuUserAction.REQUEST_PERMISSION || status == ShizukuStatus.READY_SHELL,
    )
}
