package io.github.originosfcmguardian.ui

import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import io.github.originosfcmguardian.BuildConfig
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionState
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionTargetState
import io.github.originosfcmguardian.autoprotection.masterOffAutomaticProtectionState
import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.SelectedTargetUiState
import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.privileged.ShizukuStatusSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Offline UI fixture: all callbacks are counters/no-ops; no service or device operation. */
class HomeAppsNavigationTest {
    @get:Rule val compose = createComposeRule()
    private val telegram = SelectedTargetUiState(
        SelectedTargetIdentity("org.telegram.messenger", 10123, 1L, listOf("a".repeat(64))), "Telegram")
    private val other = telegram.copy(identity = telegram.identity.copy(packageName = "example.other"), label = "Other")

    @Test fun homeConnectionSettingsIsVisibleInTopCardAndNavigationHasNoProtectionSideEffects() {
        var actions = 0
        var starts = 0
        var stops = 0
        var checks = 0
        val state = mutableStateOf(HomeUiState(shizuku = ShizukuStatusSnapshot(ShizukuStatus.READY_SHELL, "ready")))
        compose.setContent { Fixture(state.value, shizukuAction = { actions++ },
            startProtection = { starts++ }, stop = { stops++ }, check = { checks++ }) }
        compose.onNodeWithText("FCM连接时长", substring = true).assertDoesNotExist()
        listOf(ShizukuStatus.READY_SHELL, ShizukuStatus.NOT_RUNNING).forEach { status ->
            compose.runOnIdle { state.value = state.value.copy(shizuku = ShizukuStatusSnapshot(status, "fixture")) }
            // No scroll: the shortcut belongs to the first card, not a separate bottom card.
            compose.onNodeWithContentDescription("Cài đặt kết nối và chạy nền").assertIsDisplayed().performClick()
            compose.onNodeWithText("Chế độ hoạt động").assertIsDisplayed()
            compose.onNodeWithText("Quay lại").performClick()
            compose.onNodeWithContentDescription("Cài đặt kết nối và chạy nền").assertIsDisplayed()
        }
        compose.runOnIdle {
            assertEquals(0, actions); assertEquals(0, starts); assertEquals(0, stops); assertEquals(0, checks)
        }
    }

    @Test fun homeMissingOrStoppedManagerUsesExistingExplicitActionWithoutAutomaticRequests() {
        var actions = 0
        val state = mutableStateOf(HomeUiState(shizuku = ShizukuStatusSnapshot(ShizukuStatus.NOT_INSTALLED, "missing")))
        compose.setContent { Fixture(state.value, shizukuAction = { actions++ }) }
        compose.runOnIdle { assertEquals(0, actions) }
        compose.onNodeWithText("Tải Shizuku").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, actions)
            state.value = state.value.copy(shizuku = ShizukuStatusSnapshot(ShizukuStatus.NOT_RUNNING, "stopped"))
        }
        compose.onNodeWithText("Tải Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Mở Shizuku").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(2, actions) }
        compose.onNodeWithText("管理应用（0）").assertDoesNotExist()
        compose.onNodeWithContentDescription("Cài đặt kết nối và chạy nền").assertExists()
    }

    @Test fun homePermissionActionOnlyInvokesShizukuCallbackWithoutProtectionStopOrChecks() {
        var actions = 0
        var starts = 0
        var stops = 0
        var checks = 0
        val state = HomeUiState(shizuku = ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "permission fixture"),
            automaticProtection = AutomaticProtectionState(savedAuthorization = true))
        compose.setContent { Fixture(state, stop = { stops++ }, shizukuAction = { actions++ },
            check = { checks++ }, startProtection = { starts++ }) }
        compose.runOnIdle { assertEquals(0, actions); assertEquals(0, starts); assertEquals(0, stops); assertEquals(0, checks) }
        compose.onNodeWithText("Cấp quyền Shizuku").assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, actions); assertEquals(0, starts); assertEquals(0, stops); assertEquals(0, checks) }
        compose.onNodeWithText("Shizuku").assertExists()
        compose.onNodeWithText("Quay lại").assertDoesNotExist()
    }

    @Test fun homeBlockedPermissionRootAndErrorOpenManagerUsingExistingMapping() {
        var actions = 0
        val state = mutableStateOf(HomeUiState(shizuku = ShizukuStatusSnapshot(
            ShizukuStatus.PERMISSION_REQUIRED, "blocked fixture", authorizationBlocked = true)))
        compose.setContent { Fixture(state.value, shizukuAction = { actions++ }) }
        compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Mở Shizuku").assertIsDisplayed().performClick()
        listOf(ShizukuStatus.READY_ROOT, ShizukuStatus.ERROR).forEachIndexed { index, status ->
            compose.runOnIdle {
                assertEquals(index + 1, actions)
                state.value = state.value.copy(shizuku = ShizukuStatusSnapshot(status, "fixture"))
            }
            compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
            compose.onNodeWithText("Mở Shizuku").assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(3, actions) }
    }

    @Test fun homeShellReadyHidesDirectActionIncludingAfterStatusUpdate() {
        var actions = 0
        val ready = ShizukuStatusSnapshot(ShizukuStatus.READY_SHELL, "ready fixture")
        val state = mutableStateOf(HomeUiState(shizuku = ready))
        compose.setContent { Fixture(state.value, shizukuAction = { actions++ }) }
        compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Mở Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Tải Shizuku").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(shizuku = ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "fixture")) }
        compose.onNodeWithText("Cấp quyền Shizuku").assertExists()
        compose.runOnIdle { state.value = state.value.copy(shizuku = ready) }
        compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Mở Shizuku").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, actions) }
    }

    @Test fun homeShowsGeneratedBuildVersionAndSettingsEndsWithExportWithoutStoppingProtection() {
        var stops = 0
        val version = BuildConfig.VERSION_NAME
        compose.setContent { Fixture(HomeUiState(), stop = { stops++ }) }
        compose.onNodeWithText("Giới thiệu").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("OriginOS FCM Guardian").assertExists()
        compose.onNodeWithText(version).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Tìm bản mới").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Xuất nhật ký").assertDoesNotExist()
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        compose.onNodeWithText(version).assertDoesNotExist()
        compose.onNodeWithText("Giới thiệu").assertDoesNotExist()
        openSettings()
        compose.onNodeWithText("Giới thiệu").assertDoesNotExist()
        compose.onNodeWithText(version).assertDoesNotExist()
        compose.onNodeWithText("Tìm bản mới").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, stops) }
        compose.onNodeWithText("Cài đặt chạy nền").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cài đặt hiện thông báo").assertExists()
        compose.onNodeWithText("Mở cài đặt tự khởi động").assertExists()
        compose.onNodeWithContentDescription("Công tắc ẩn khỏi đa nhiệm").assertExists()
        compose.onNodeWithText("后台与通知").assertDoesNotExist()
        compose.onNodeWithText("自启动设置").assertDoesNotExist()
        compose.onNodeWithText("诊断").assertDoesNotExist()
        compose.onNodeWithText("Xuất nhật ký").performScrollTo().assertIsDisplayed().assertHasClickAction()
        compose.onAllNodesWithText("Xuất nhật ký").assertCountEquals(1)
        compose.onNodeWithText("包含软件信息").assertDoesNotExist()
        compose.onNodeWithText("导出脱敏日志").assertDoesNotExist()
        compose.onNodeWithText("Quay lại").performClick()
        compose.onNodeWithText("Giới thiệu").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(version).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Xuất nhật ký").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, stops) }
    }

    @Test fun homeIsCompactAndSecondaryReturnPreservesAppsSearch() {
        compose.setContent { Fixture(HomeUiState(selectedTargets = listOf(telegram, other))) }
        compose.onNodeWithText("Shizuku").assertExists()
        compose.onNodeWithText("原始状态记录").assertDoesNotExist()
        compose.onNodeWithText("定期巡检").assertDoesNotExist()
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        compose.onNodeWithContentDescription("Tìm theo tên hoặc tên gói").performTextInput("Other")
        compose.onNodeWithTag("app-details:${other.identity.packageName}:true").assertExists()
        compose.onNodeWithText("Telegram").assertDoesNotExist()
        openSettings()
        compose.onNodeWithText("Chế độ hoạt động").assertExists()
        compose.onNodeWithText("Quay lại").performClick()
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        try {
            // Discriminate navigation/focus from search filtering before changing production.
            compose.onNodeWithText("Quay lại").assertDoesNotExist()
            compose.onNodeWithContentDescription("已保护（0）").assertExists()
            compose.onNodeWithContentDescription("Thẻ Ứng dụng").assertIsSelected()
            compose.onNodeWithContentDescription("Tìm theo tên hoặc tên gói").assertTextContains("Other")
            compose.onNodeWithTag("app-details:${other.identity.packageName}:true").assertExists()
        } catch (failure: AssertionError) {
            // Synthetic fixture only: contains no installed-app data or pairing secrets.
            compose.onRoot().printToLog("GuardianSyntheticNavigation")
            compose.onRoot(useUnmergedTree = true).printToLog("GuardianSyntheticNavigationRaw")
            throw failure
        }
        compose.onNodeWithText("Telegram").assertDoesNotExist()
    }

    @Test fun eachRecipientHasOwnAutomaticToggleAndRowDetailsOnlyShowRecheck() {
        compose.setContent { Fixture(HomeUiState(selectedTargets = listOf(telegram, other))) }
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        compose.onNodeWithContentDescription("Telegram 自动保护选择").assertExists()
        compose.onNodeWithContentDescription("Other 自动保护选择").assertExists()
        compose.onNodeWithText("example.other").assertExists()
        compose.onNodeWithTag("app-details:${other.identity.packageName}:true").performClick()
        compose.onNodeWithText("Cài đặt hệ thống").assertDoesNotExist()
        compose.onNodeWithText("Bỏ").assertDoesNotExist()
        compose.onNodeWithText("Chi tiết").assertDoesNotExist()
        compose.onNodeWithText("kiểm tra lại").assertExists()
        compose.onNodeWithText("复检结果：尚未检查").assertExists()
    }

    @Test fun platformBackReturnsFromSecondaryThenAppsToHome() {
        var activity: ComponentActivity? = null
        compose.setContent {
            activity = generateSequence(LocalContext.current) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<ComponentActivity>().first()
            Fixture(HomeUiState())
        }
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        openSettings()
        compose.runOnIdle { checkNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Shizuku").assertExists()
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        compose.onNodeWithContentDescription("已保护（0）").assertExists()
        compose.runOnIdle { checkNotNull(activity).onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Shizuku").assertExists()
    }

    @Test fun homeMasterOffRetainsAppChoicesAndNavigationDoesNotStopAgain() {
        var stops = 0
        val state = mutableStateOf(HomeUiState(selectedTargets = listOf(telegram),
            fcmProtection = io.github.originosfcmguardian.fcmprotection.FcmProtectionUiState(configured = true), automaticProtection =
            AutomaticProtectionState(masterEnabled = true, savedAuthorization = true, targets = listOf(
                AutomaticProtectionTargetState(telegram.identity, savedAuthorization = true)))))
        compose.setContent { Fixture(state.value, stop = {
            stops++
            state.value = state.value.copy(automaticProtection = masterOffAutomaticProtectionState(
                state.value.automaticProtection, "已关闭；应用选择保留"))
        }) }
        compose.onNodeWithContentDescription("Công tắc bảo vệ thông báo FCM").performScrollTo().assertIsOn().performClick()
        compose.onNodeWithContentDescription("Công tắc bảo vệ thông báo FCM").assertIsOff()
        compose.onNodeWithContentDescription("Thẻ Ứng dụng").performClick()
        compose.onNodeWithContentDescription("已保护（1）").assertExists()
        compose.onNodeWithContentDescription("Telegram 自动保护选择").assertIsOn()
        openSettings()
        compose.onNodeWithText("Cài đặt chạy nền").assertExists()
        compose.onNodeWithText("诊断").assertDoesNotExist()
        compose.onNodeWithText("Quay lại").performClick()
        compose.onNodeWithContentDescription("Công tắc bảo vệ thông báo FCM").assertIsOff()
        compose.runOnIdle { assertEquals(1, stops); assertEquals(listOf(telegram.identity), state.value.automaticProtection.configuredIdentities) }
    }

    private fun openSettings() {
        compose.onNodeWithContentDescription("Thẻ Trang chủ").performClick()
        compose.onNodeWithContentDescription("Cài đặt kết nối và chạy nền").performScrollTo().performClick()
    }

    @Composable private fun Fixture(state: HomeUiState, stop: () -> Unit = {}, stopMonitor: () -> Unit = {},
        shizukuAction: () -> Unit = {}, check: () -> Unit = {}, startProtection: () -> Unit = {}) {
        val visibleState = state.copy(visibleApps = state.selectedTargets.map {
            VisibleProtectionApp(it.identity.packageName, it.label, it.identity, supported = true)
        }, visibleAppsLoadState = HomeSourceLoadState.LOADED)
        MaterialTheme { HomeScreen(state = visibleState, onShizukuAction = shizukuAction,
            onOpenAutostartSettings = {}, onShowTargetSelection = {}, onDismissTargetSelection = {},
            onSetTargetSelected = { _, _ -> }, onCheckTarget = { check() },
            onClearCorruptTargetSelection = {},

             onStopAutomaticProtection = stop,
            onRequestAutomaticProtection = startProtection, onConfirmAutomaticProtection = startProtection,
            onRequestAppAutomaticProtection = { startProtection() }) }
    }
}
