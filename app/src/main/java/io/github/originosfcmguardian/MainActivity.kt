package io.github.originosfcmguardian

import android.app.StatusBarManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.originosfcmguardian.ui.GuardianTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import io.github.originosfcmguardian.ui.HomeScreen
import io.github.originosfcmguardian.ui.HomeViewModel
import io.github.originosfcmguardian.ui.RecentsVisibility
import io.github.originosfcmguardian.autostart.AutostartSettingsLauncher
import io.github.originosfcmguardian.autoprotection.GuardianTileService
import io.github.originosfcmguardian.autoprotection.GUARDIAN_TILE_LABEL
import io.github.originosfcmguardian.diagnostics.DiagnosticReportFormat

class MainActivity : ComponentActivity() {
    private val viewModel: HomeViewModel by viewModels()
    private val combinedDiagnosticExportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument(DiagnosticReportFormat.JSON.mimeType),
    ) { uri -> viewModel.saveCombinedDiagnosticReportExport(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Retire only the obsolete experimental pairing result, not active protection notifications.
        getSystemService(NotificationManager::class.java).cancel(4107)
        enableEdgeToEdge()
        setContent {
            GuardianTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                HomeScreen(
                    state = state,
                    onShizukuAction = viewModel::requestShizukuAccess,
                    onOpenAutostartSettings = {
                        openGuardianAutostartSettings()
                    },
                    onShowTargetSelection = viewModel::showTargetSelection,
                    onDismissTargetSelection = viewModel::dismissTargetSelection,
                    onSetTargetSelected = viewModel::setTargetSelected,
                    onCheckTarget = viewModel::checkSelectedTarget,
                    onCheckVisibleApp = viewModel::checkVisibleApp,
                    onRecheckSelectedApps = viewModel::checkSelectedApps,
                    onClearCorruptTargetSelection = viewModel::clearCorruptTargetSelection,
                    onExportCombinedDiagnosticReport = ::exportCombinedDiagnosticReport,
                    onOpenFcmDiagnostics = { io.github.originosfcmguardian.fcm.openGmsDiagnostics(this) },
                    onRequestFcmProtection = viewModel::requestFcmProtection,
                    onConfirmFcmProtection = viewModel::confirmPushProtection,
                    onDismissFcmProtection = viewModel::dismissFcmProtection,
                    onDisableFcmProtection = viewModel::disableFcmProtection,
                    onRequestStoppedRecovery = viewModel::requestStoppedRecovery,
                    onConfirmStoppedRecovery = viewModel::confirmStoppedRecovery,
                    onDismissStoppedRecovery = viewModel::dismissStoppedRecovery,
                    onReconcileStoppedRecovery = viewModel::reconcileStoppedRecovery,
                    onRequestAutomaticProtection = viewModel::requestPushProtection,
                    onConfirmAutomaticProtection = viewModel::confirmAutomaticProtection,
                    onDismissAutomaticProtection = viewModel::dismissAutomaticProtection,
                    onStopAutomaticProtection = viewModel::stopPushProtection,
                    onRequestTargetAutomaticProtection = viewModel::requestTargetAutomaticProtection,
                    onRequestAppAutomaticProtection = viewModel::requestAppAutomaticProtection,
                    onRefreshApps = viewModel::refreshVisibleApps,
                    onShowSystemAppsChanged = viewModel::setShowSystemApps,
                    onStopTargetAutomaticProtection = viewModel::stopTargetAutomaticProtection,
                    onOpenProtectionNotificationSettings = {
                        io.github.originosfcmguardian.autoprotection.AutomaticProtectionRuntime.openNotificationSettings(this)
                    },
                    onRefreshShizuku = viewModel::refreshShizuku,
                    onOpenShizuku = viewModel::openShizuku,
                    onRequestAddGuardianTile = ::requestAddGuardianTile,
                    onSetHiddenFromRecents = { hidden ->
                        viewModel.refreshRecentsPreference(RecentsVisibility.set(this, hidden))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshShizuku()
        viewModel.refreshProtectionNotificationVisibility()
        viewModel.onActivityResumed()
        viewModel.refreshRecentsPreference(RecentsVisibility.apply(this))
    }

    override fun onPause() {
        viewModel.onAppBackgrounded()
        super.onPause()
    }

    override fun onDestroy() {
        if (isFinishing) viewModel.closeForActivityExit()
        super.onDestroy()
    }

    internal fun openGuardianAutostartSettings() {
        viewModel.onAutostartSettingsLaunchResult(AutostartSettingsLauncher.open(this))
    }

    private fun exportCombinedDiagnosticReport() {
        viewModel.prepareCombinedDiagnosticReportExport {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) || isFinishing || isDestroyed) {
                false
            } else {
                combinedDiagnosticExportLauncher.launch(DiagnosticReportFormat.JSON.fileName)
                true
            }
        }
    }

    private fun requestAddGuardianTile(result: (String) -> Unit) {
        val manual = "Kéo Trung tâm điều khiển xuống, vào chỉnh sửa, rồi kéo ô “Bảo vệ thông báo” vào khu vực hay dùng."
        if (Build.VERSION.SDK_INT < 33) { result(manual); return }
        runCatching {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, GuardianTileService::class.java), GUARDIAN_TILE_LABEL,
                Icon.createWithResource(this, R.drawable.ic_guardian_tile), mainExecutor,
            ) { response ->
                result(when (response) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Đã thêm ô “Bảo vệ thông báo”, có thể đổi vị trí trong Trung tâm điều khiển."
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Ô “Bảo vệ thông báo” đã có trong Trung tâm điều khiển, vào chỉnh sửa để đổi vị trí."
                    else -> "Chưa thêm. $manual"
                })
            }
        }.onFailure { result("Chưa mở được màn hình thêm của hệ thống. $manual") }
    }
}
