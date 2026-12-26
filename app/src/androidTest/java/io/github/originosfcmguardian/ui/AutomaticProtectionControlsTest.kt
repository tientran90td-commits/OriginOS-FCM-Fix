package io.github.originosfcmguardian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.originosfcmguardian.autoprotection.AutomaticProtectionState
import io.github.originosfcmguardian.autoprotection.ProtectionNotificationVisibility
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** UI fixtures only. No service launch, permission grant or recovery operation. */
class AutomaticProtectionControlsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun notificationSettingsRemainReachableAsSystemVisibilityChanges() {
        val visibility = mutableStateOf(ProtectionNotificationVisibility.ALLOWED)
        var settingsOpened = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(masterEnabled = true, savedAuthorization = true), false, false, null,
                { error("Unexpected enable") }, { error("Unexpected revoke") }, {},
                onOpenNotificationSettings = { settingsOpened++; true }, showProtectionControls = false,
                notificationVisibility = visibility.value)
        } }
        compose.onNodeWithText("Thông báo bảo vệ: được phép hiện").assertExists()
        compose.onNodeWithText("Cài đặt hiện thông báo").assertIsEnabled().performClick()
        compose.runOnIdle { visibility.value = ProtectionNotificationVisibility.BLOCKED }
        compose.onNodeWithText("Thông báo bảo vệ: hệ thống đã tắt").assertExists()
        compose.onNodeWithText("Thông báo bảo vệ: được phép hiện").assertDoesNotExist()
        compose.onNodeWithText("Cài đặt hiện thông báo").assertIsEnabled().performClick()
        compose.runOnIdle { visibility.value = ProtectionNotificationVisibility.UNKNOWN }
        compose.onNodeWithText("Thông báo bảo vệ: chưa rõ trạng thái").assertExists()
        compose.onNodeWithText("Thông báo bảo vệ: hệ thống đã tắt").assertDoesNotExist()
        compose.onNodeWithText("Cài đặt hiện thông báo").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(3, settingsOpened) }
    }

    @Test fun failedNotificationSettingsLaunchReportsFailureAndAllowsRetry() {
        var settingsOpened = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(), false, false, null,
                { error("Unexpected enable") }, { error("Unexpected revoke") }, {},
                onOpenNotificationSettings = { ++settingsOpened > 1 }, showProtectionControls = false)
        } }
        val failure = "Mở bị lỗi, hãy chỉnh trong phần quản lý thông báo của hệ thống."
        compose.onNodeWithText("Cài đặt hiện thông báo").performClick()
        compose.onNodeWithText(failure).assertExists()
        compose.onNodeWithText("Cài đặt hiện thông báo").assertIsEnabled().performClick()
        compose.onNodeWithText(failure).assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, settingsOpened) }
    }

    @Test fun enablingRequiresConfirmationAndCancelDoesNotGrant() {
        var grants = 0
        var cancels = 0
        compose.setContent { MaterialTheme { AutomaticProtectionConfirmation({ grants++ }, { cancels++ }) } }
        compose.runOnIdle { assertEquals(0, grants) }
        compose.onNodeWithText("Hủy").performClick()
        compose.runOnIdle { assertEquals(0, grants); assertEquals(1, cancels) }
        compose.onNodeWithText("Cấp quyền và chọn").performClick()
        compose.runOnIdle { assertEquals(1, grants) }
    }
    @Test fun activeSwitchCanAlwaysStopEvenWhenEnablePrerequisitesLost() {
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(masterEnabled = true, enabled = true), false, false, null,
                { error("Unexpected enable") }, { stops++ }, {})
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }
    @Test fun hiddenTaskChoiceRequiresConfirmationAndDoesNotStartProtection() {
        var hidden = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(), false, false, null,
                { error("Unexpected enable") }, {}, { if (it) hidden++ })
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Công tắc ẩn khỏi đa nhiệm").performClick()
        compose.runOnIdle { assertEquals(0, hidden) }
        compose.onNodeWithText("Hãy khóa ứng dụng trong đa nhiệm trước rồi mới ẩn. Sau khi ẩn, vẫn mở được Guardian từ màn hình chính.").assertExists()
        compose.onNodeWithText("Ẩn").performClick()
        compose.runOnIdle { assertEquals(1, hidden) }
    }
    @Test fun startingSessionCanBeStoppedBeforeEnabled() {
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(masterEnabled = true, busy = true), false, false, null,
                { error("Unexpected second enable") }, { stops++ }, {})
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }
    @Test fun savedGrantCanBeRevokedWithoutShellOrLiveService() {
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(masterEnabled = true, savedAuthorization = true), false, false, null,
                { error("Unexpected enable") }, { stops++ }, {})
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsEnabled()
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }
    @Test fun failedStopPersistenceAlwaysExposesRetry() {
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(revocationSaveFailed = true), false, false, null,
                { error("Unexpected enable") }, { stops++ }, {})
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsNotEnabled()
        compose.onNodeWithText("Lưu lại trạng thái tắt").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }

    @Test fun pendingMasterOnCannotBeClickedIntoAnOffRequest() {
        val state = mutableStateOf(AutomaticProtectionState())
        var starts = 0
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionToggle(state.value, canEnable = true,
                onEnable = { starts++; state.value = state.value.copy(busy = true) },
                onDisable = { stops++ })
        } }
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").performClick()
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsNotEnabled().performClick()
        compose.runOnIdle { assertEquals(1, starts); assertEquals(0, stops) }
    }

    @Test fun waitingForPrivilegeKeepsStopReachableWithoutClaimingProtection() {
        var stops = 0
        compose.setContent { MaterialTheme {
            AutomaticProtectionCard(AutomaticProtectionState(masterEnabled = true, waitingForPrivilege = true, savedAuthorization = true),
                false, false, null, { error("Unexpected enable") }, { stops++ }, {})
        } }
        compose.onNodeWithText("Đang chờ Shizuku").assertExists()
        compose.onNodeWithText("Đang bảo vệ").assertDoesNotExist()
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, stops) }
    }
}
