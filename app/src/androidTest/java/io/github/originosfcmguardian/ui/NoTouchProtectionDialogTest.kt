package io.github.originosfcmguardian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Dialog fixture only: no system request, service launch, activation or device mutation. */
class NoTouchProtectionDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun addingRequiresButtonAndDialogExplainsConsentAndManualFallback() {
        var requests = 0
        compose.setContent { MaterialTheme {
            NoTouchProtectionDialog({}, { callback -> requests++; callback("系统添加入口暂不可用") })
        } }
        compose.runOnIdle { assertEquals(0, requests) }
        compose.onNodeWithText("Thêm ô “Bảo vệ thông báo” vào Trung tâm điều khiển; mỗi lần kéo xuống, ô này có thể bật lại bảo vệ nếu bị ngắt bất ngờ.").assertExists()
        compose.onNodeWithText("Hãy giữ Shizuku và Bảo vệ thông báo FCM luôn bật. Nếu bạn tự tắt bảo vệ, ứng dụng sẽ không tự bật lại.").assertExists()
        compose.onNodeWithText("Thêm ô").performClick()
        compose.runOnIdle { assertEquals(1, requests) }
        compose.onNodeWithText("系统添加入口暂不可用").assertExists()
    }
}
