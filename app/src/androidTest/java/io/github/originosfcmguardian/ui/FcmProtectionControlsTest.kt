package io.github.originosfcmguardian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.originosfcmguardian.fcmprotection.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic UI only; never starts actual protection or privileged actions. */
class FcmProtectionControlsTest {
    @get:Rule val compose = createComposeRule()
    @Test fun unifiedControlNeedsExplicitConfirmationAndKeepsBranchesInternal() {
        var requests = 0
        val ready = HomeUiState(recoveryFirmwareSupported = true,
            targetSelectionLoadState = HomeSourceLoadState.LOADED,
            stoppedRecovery = StoppedRecoveryUiState(loaded = true))
        compose.setContent { MaterialTheme { PushProtectionCard(ready, { requests++ }, {}) } }
        compose.onNodeWithText("Bảo vệ thông báo FCM").assertExists()
        compose.onAllNodesWithContentDescription("Công tắc bảo vệ thông báo FCM").assertCountEquals(1)
        compose.onNodeWithContentDescription("Công tắc tổng tự động bảo vệ").assertDoesNotExist()
        compose.onNodeWithContentDescription("Công tắc bảo vệ FCM").assertDoesNotExist()
        compose.onNodeWithText("Đã bật được --:--:--").assertExists()
        compose.onNodeWithText("FCM连接时长", substring = true).assertDoesNotExist()
        compose.onNodeWithText("FCM 保护（试用）").assertDoesNotExist()
        compose.onNodeWithText("Heartbeat định kỳ").assertDoesNotExist()
        compose.onNodeWithText("Khôi phục FCM").assertDoesNotExist()
        compose.onNodeWithText("低频心跳（试用）").assertDoesNotExist()
        compose.onNodeWithText("FCM 恢复（试用）").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, requests) }
        compose.onNodeWithContentDescription("Công tắc bảo vệ thông báo FCM").performClick()
        compose.runOnIdle { assertEquals(1, requests) }
    }
    @Test fun combinedDialogDoesNotConfirmUntilUserClicks() {
        var confirms = 0
        compose.setContent { MaterialTheme { FcmProtectionConfirmation({ confirms++ }, {}) } }
        compose.onNodeWithText("Bật bảo vệ thông báo FCM?").assertExists()
        compose.onNodeWithText("Tự khôi phục khả năng chạy nền cho các ứng dụng đã chọn và duy trì kết nối FCM.").assertExists()
        compose.onNodeWithText("开启 FCM 保护试用？").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0, confirms) }
        compose.onNodeWithText("Bật").performClick()
        compose.runOnIdle { assertEquals(1, confirms) }
    }
}
