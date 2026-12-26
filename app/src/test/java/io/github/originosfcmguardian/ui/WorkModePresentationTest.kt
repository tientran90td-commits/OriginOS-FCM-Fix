package io.github.originosfcmguardian.ui

import io.github.originosfcmguardian.privileged.ShizukuStatus
import io.github.originosfcmguardian.privileged.ShizukuStatusSnapshot
import org.junit.Assert.*
import org.junit.Test

class WorkModePresentationTest {
    @Test fun unavailableStatesExposeInstallationStartupAndDirectAuthorizationActions() {
        assertEquals("Tải Shizuku", shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.NOT_INSTALLED, "")).actionLabel)
        assertEquals("Mở Shizuku", shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.NOT_RUNNING, "")).actionLabel)
        assertEquals("Cấp quyền Shizuku", shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "")).actionLabel)
    }

    @Test fun blockedAuthorizationGoesToManagerAndReadyDoesNotEnableProtection() {
        assertEquals("Mở Shizuku", shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "", true)).actionLabel)
        val ready = shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.READY_SHELL, ""))
        assertNull(ready.actionLabel)
        assertEquals("Sẵn sàng", ready.statusLabel)
        assertTrue(ready.summary.isBlank())
        assertEquals("Shizuku", CURRENT_RECOVERY_BACKEND_LABEL)
    }

    @Test fun rootAndErrorAreActionableButNeverPresentedAsReady() {
        for (status in listOf(ShizukuStatus.READY_ROOT, ShizukuStatus.ERROR)) {
            val presentation = shizukuWorkModePresentation(ShizukuStatusSnapshot(status, ""))
            assertEquals("Mở Shizuku", presentation.actionLabel)
            assertFalse(presentation.statusLabel.contains("就绪"))
        }
    }

    @Test fun permissionGuidanceDescribesTheActionWithoutExposingTechnicalDetails() {
        val required = shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "technical UID fixture"))
        val blocked = shizukuWorkModePresentation(ShizukuStatusSnapshot(ShizukuStatus.PERMISSION_REQUIRED, "technical UID fixture", true))
        assertEquals("Hãy cấp quyền cho Guardian dùng Shizuku.", required.summary)
        assertEquals("Hãy cho phép Guardian trong Shizuku.", blocked.summary)
        assertFalse(required.summary.contains("technical UID"))
        assertFalse(blocked.summary.contains("technical UID"))
    }
}
