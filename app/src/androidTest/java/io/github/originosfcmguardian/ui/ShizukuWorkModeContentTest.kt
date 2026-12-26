package io.github.originosfcmguardian.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.privileged.ShizukuStatusSnapshot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Synthetic snapshots/counters only: never installs, requests permission or starts a service. */
class ShizukuWorkModeContentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun installStartAndAuthorizationAreExplicitUserActions() {
        val snapshot = mutableStateOf(ShizukuStatusSnapshot(ShizukuStatus.NOT_INSTALLED, "fixture"))
        var actions = 0
        compose.setContent {
            MaterialTheme { Column { ShizukuWorkModeContent(snapshot.value, { actions++ }, {}, {}, {}) } }
        }
        compose.onNodeWithText("Tải Shizuku").assertExists()
        compose.runOnIdle {
            assertEquals(0, actions)
            snapshot.value = ShizukuStatusSnapshot(ShizukuStatus.NOT_RUNNING, "fixture")
        }
        compose.onNodeWithText("Mở Shizuku").assertExists()
        compose.runOnIdle { snapshot.value = ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "请授权 Guardian") }
        compose.onNodeWithText("Cấp quyền Shizuku").performClick()
        compose.runOnIdle { assertEquals(1, actions) }
        compose.onNodeWithText("配置内置服务").assertDoesNotExist()
        compose.onNodeWithText("开始通知配对").assertDoesNotExist()
    }

    @Test fun blockedAuthorizationUsesManagerAndReadyDoesNotEnableProtection() {
        val snapshot = mutableStateOf(ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "fixture", true))
        var actions = 0
        var manager = 0
        compose.setContent {
            MaterialTheme { Column { ShizukuWorkModeContent(snapshot.value, { actions++ }, {}, { manager++ }, {}) } }
        }
        compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
        compose.onNodeWithText("Hãy cho phép Guardian trong Shizuku.").assertExists()
        compose.onNodeWithText("Mở Shizuku").performClick()
        compose.runOnIdle {
            assertEquals(1, actions)
            snapshot.value = ShizukuStatusSnapshot(ShizukuStatus.READY_SHELL, "synthetic shell UID 2000")
        }
        compose.onNodeWithText("Sẵn sàng").assertExists()
        compose.onNodeWithText("Cấp quyền Shizuku").assertDoesNotExist()
        compose.onNodeWithText("synthetic shell UID 2000").assertDoesNotExist()
        compose.onNodeWithText("连接详情").assertDoesNotExist()
        compose.onNodeWithText("收起连接详情").assertDoesNotExist()
        compose.onNodeWithText("Mở Shizuku").performClick()
        compose.runOnIdle { assertEquals(1, manager) }
    }

    @Test fun rootAndErrorRemainActionableAndNoTouchHelpIsPreserved() {
        val snapshot = mutableStateOf(ShizukuStatusSnapshot(ShizukuStatus.READY_ROOT, "fixture"))
        var actions = 0
        var refreshes = 0
        var help = 0
        compose.setContent {
            MaterialTheme { Column { ShizukuWorkModeContent(snapshot.value, { actions++ }, { refreshes++ }, {}, { help++ }) } }
        }
        compose.onNodeWithText("Kiểu khởi động không được hỗ trợ").assertExists()
        compose.onNodeWithText("Mở Shizuku").performClick()
        compose.runOnIdle { snapshot.value = ShizukuStatusSnapshot(ShizukuStatus.ERROR, "fixture") }
        compose.onNodeWithText("Trạng thái bất thường").assertExists()
        compose.onNodeWithText("Làm mới trạng thái").performClick()
        compose.onNodeWithText("Tự giữ bảo vệ").performClick()
        compose.runOnIdle {
            assertEquals(1, actions)
            assertEquals(1, refreshes)
            assertEquals(1, help)
        }
    }
}
