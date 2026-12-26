package io.github.originosfcmguardian.ui

import io.github.originosfcmguardian.gmsheartbeat.GmsAutoHeartbeatUiState
import io.github.originosfcmguardian.core.gms.GmsHeartbeatStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class GmsAutoHeartbeatPresentationTest {
    @Test fun legacyConsentScopeDoesNotAdvertiseCrossBootContinuation() {
        assertTrue(gmsAutoHeartbeatScopeText(GmsAutoHeartbeatUiState(consentVersion = 2)).contains("仅允许同次开机"))
        assertTrue(gmsAutoHeartbeatScopeText(GmsAutoHeartbeatUiState(consentVersion = 2)).contains("不自动升级"))
        assertTrue(gmsAutoHeartbeatScopeText(GmsAutoHeartbeatUiState(consentVersion = 1)).contains("不允许冷进程"))
        val text = gmsAutoHeartbeatScopeText(GmsAutoHeartbeatUiState(consentVersion = 3))
        assertTrue(text.contains("手机重启后")); assertTrue(text.contains("Shizuku 就绪"))
        assertTrue(text.contains("重新等待至少15分钟")); assertFalse(text.contains("Đang được bảo vệ"))
    }
    @Test fun savedPreferenceIsNotRunningAuthority() {
        assertEquals("Đã lưu lựa chọn · heartbeat đang tạm dừng", gmsAutoHeartbeatHeadline(
            GmsAutoHeartbeatUiState(configured = true, requiresConfirmation = true)))
        assertEquals("Chưa bật heartbeat định kỳ", gmsAutoHeartbeatHeadline(GmsAutoHeartbeatUiState()))
    }
    @Test fun pendingStopCannotShowActiveOrSuccessfulProtection() {
        assertEquals("Đang kiểm tra phiên heartbeat", gmsAutoHeartbeatHeadline(GmsAutoHeartbeatUiState(
            configured = true, active = true, stopPending = true, lastStatus = GmsHeartbeatStatus.REQUESTED)))
    }
    @Test fun activeSessionIsNotConnectionOrDeliveryVerdict() {
        assertEquals("Đã bật phiên · tối thiểu 15 phút", gmsAutoHeartbeatHeadline(
            GmsAutoHeartbeatUiState(configured = true, active = true)))
    }
    @Test fun cleanResumeConsentDoesNotClaimAnActiveSession() {
        assertEquals("Đã tạm dừng heartbeat · chờ dịch vụ chạy lại", gmsAutoHeartbeatHeadline(
            GmsAutoHeartbeatUiState(configured = true, resumeAuthorized = true)))
        assertEquals("Đã lưu lựa chọn · heartbeat đang tạm dừng", gmsAutoHeartbeatHeadline(
            GmsAutoHeartbeatUiState(configured = true, resumeAuthorized = true, requiresConfirmation = true)))
    }
}
