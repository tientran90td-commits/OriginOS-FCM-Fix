package io.github.originosfcmguardian.update

internal enum class UpdateInstallLaunch { NONE, SOURCE_PERMISSION, INSTALLER }
internal data class UpdateInstallDecision(val phase: AppUpdatePhase, val launch: UpdateInstallLaunch,
    val message: String? = null)

/** Returning from Settings is not consent: check its current result without reopening on denial. */
internal fun updateInstallDecision(apkValid: Boolean, permissionGranted: Boolean,
    allowPermissionRequest: Boolean): UpdateInstallDecision = when {
    !apkValid -> UpdateInstallDecision(AppUpdatePhase.AVAILABLE, UpdateInstallLaunch.NONE,
        "Xác minh bản cập nhật bị lỗi, hãy tải lại")
    permissionGranted -> UpdateInstallDecision(AppUpdatePhase.INSTALLING, UpdateInstallLaunch.INSTALLER)
    allowPermissionRequest -> UpdateInstallDecision(AppUpdatePhase.READY, UpdateInstallLaunch.SOURCE_PERMISSION,
        "Hãy cho phép cài bản cập nhật")
    else -> UpdateInstallDecision(AppUpdatePhase.READY, UpdateInstallLaunch.NONE, "Hãy cho phép cài bản cập nhật")
}

/** Cancellation can be retried. A delayed installer result cannot reset a newer check/download. */
internal fun updateInstallerReturned(state: AppUpdateUiState): AppUpdateUiState =
    if (state.phase == AppUpdatePhase.INSTALLING) state.copy(phase = AppUpdatePhase.READY,
        message = "Nếu chưa cài được, có thể thử lại", launch = null) else state
