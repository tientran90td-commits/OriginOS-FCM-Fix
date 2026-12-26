package io.github.originosfcmguardian.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.originosfcmguardian.autostart.SelectedTargetIdentity
import io.github.originosfcmguardian.autostart.SelectedTargetUiState
import io.github.originosfcmguardian.autostart.TargetStoppedSnapshot
import io.github.originosfcmguardian.autostart.TargetStoppedStatus
import io.github.originosfcmguardian.recovery.StoppedRecoveryOutcome
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated UI fixtures; never bind Shizuku or mutate the phone. */
@RunWith(AndroidJUnit4::class)
class StoppedRecoveryControlsTest {
    @get:Rule val compose = createComposeRule()
    private val target = SelectedTargetUiState(
        SelectedTargetIdentity("org.telegram.messenger", 10434, 100, listOf("a".repeat(64))), "Telegram",
        stoppedSnapshot = TargetStoppedSnapshot(TargetStoppedStatus.STOPPED, 10),
    )

    @Test fun showingConfirmationDoesNotExecuteAndCancelOnlyDismisses() {
        var confirmed = 0
        var dismissed = 0
        compose.setContent { MaterialTheme {
            StoppedRecoveryConfirmation({ confirmed++ }, { dismissed++ })
        } }
        compose.runOnIdle { assertEquals(0, confirmed) }
        compose.onNodeWithText("Hủy").performClick()
        compose.runOnIdle { assertEquals(0, confirmed); assertEquals(1, dismissed) }
    }

    @Test fun explicitConfirmationIsRequired() {
        var confirmed = 0
        compose.setContent { MaterialTheme { StoppedRecoveryConfirmation({ confirmed++ }, {}) } }
        compose.onNodeWithText("Khôi phục").performClick()
        compose.runOnIdle { assertEquals(1, confirmed) }
    }

    @Test fun unknownReceiptOffersOnlyReadonlyReconciliation() {
        var reads = 0
        compose.setContent { MaterialTheme {
            StoppedRecoveryReceipt(StoppedRecoveryUiState(loaded = true, needsReconcile = true)) { reads++ }
        } }
        compose.onNodeWithText("Khôi phục nhận tin").assertDoesNotExist()
        compose.onNodeWithText("Xem kết quả lần trước").performClick()
        compose.runOnIdle { assertEquals(1, reads) }
    }

    @Test fun busyReceiptCannotReenter() {
        compose.setContent { MaterialTheme {
            StoppedRecoveryReceipt(StoppedRecoveryUiState(loaded = true, busy = true, needsReconcile = true)) {
                error("Unexpected callback")
            }
        } }
        compose.onNodeWithText("Đang kiểm tra…").assertIsNotEnabled()
    }

    @Test fun recheckingReceiptTargetDisablesReconciliation() {
        compose.setContent { MaterialTheme {
            StoppedRecoveryReceipt(StoppedRecoveryUiState(loaded = true, needsReconcile = true),
                target, reconcileBusy = true) { error("Read session reentered") }
        } }
        compose.onNodeWithText("Xem kết quả lần trước").assertIsNotEnabled()
    }

    @Test fun recoveryShowsDisabledProgressThenTransientCompletionAndKeepsReceipt() {
        val running = StoppedRecoveryUiState(loaded = true, busy = true, phase = StoppedRecoveryPhase.RECOVERING,
            activeIdentity = target.identity, recordIdentity = target.identity)
        val state = mutableStateOf(running)
        val currentTarget = mutableStateOf(target)
        compose.setContent { MaterialTheme { Column {
            StoppedRecoveryAction(stoppedRecoveryActionPresentation(currentTarget.value, state.value, false)) {
                error("Unexpected recovery callback")
            }
            StoppedRecoveryReceipt(state.value, currentTarget.value) {}
        } } }
        compose.onNodeWithText("Đang khôi phục…").assertIsNotEnabled()
        compose.runOnIdle {
            currentTarget.value = target.copy(stoppedSnapshot = TargetStoppedSnapshot(TargetStoppedStatus.NOT_STOPPED, 20))
            state.value = running.copy(busy = false, phase = StoppedRecoveryPhase.SUCCESS,
                receiptOutcome = StoppedRecoveryOutcome.FLAG_CLEARED, showSuccessButton = true)
        }
        compose.onNodeWithText("Khôi phục xong").assertIsNotEnabled()
        compose.onNodeWithText("Thành công: đã gỡ trạng thái buộc dừng").assertExists()
        compose.runOnIdle { state.value = state.value.copy(showSuccessButton = false) }
        compose.onNodeWithText("Khôi phục xong").assertDoesNotExist()
        compose.onNodeWithText("Khôi phục nhận tin").assertDoesNotExist()
        compose.onNodeWithText("Thành công: đã gỡ trạng thái buộc dừng").assertExists()
    }

    @Test fun recheckingOneTargetLeavesOtherTargetEnabled() {
        var otherChecks = 0
        val other = target.copy(identity = target.identity.copy(packageName = "example.other"), label = "Other")
        compose.setContent { MaterialTheme { Column {
            SelectedTargetDetails(target, true, StoppedRecoveryUiState(), false,
                onCheck = { error("Busy target reentered") }, onSettings = {}, onRemove = {},
                onRequestRecovery = {}, onReconcile = {})
            SelectedTargetDetails(other, false, StoppedRecoveryUiState(), false,
                onCheck = { otherChecks++ }, onSettings = {}, onRemove = {},
                onRequestRecovery = {}, onReconcile = {})
        } } }
        compose.onNodeWithText("Đang kiểm tra…").assertIsNotEnabled()
        compose.onNodeWithText("kiểm tra lại").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(1, otherChecks) }
    }

    @Test fun unconfirmedReceiptDoesNotShowSuccessEvenWithUnrelatedNormalReadFalse() {
        compose.setContent { MaterialTheme { Column {
            StoppedRecoveryReceipt(StoppedRecoveryUiState(loaded = true, needsReconcile = true,
                phase = StoppedRecoveryPhase.UNCONFIRMED, recordIdentity = target.identity,
                receiptOutcome = StoppedRecoveryOutcome.UNCONFIRMED),
                target.copy(stoppedSnapshot = TargetStoppedSnapshot(TargetStoppedStatus.NOT_STOPPED, 20))) {}
        } } }
        compose.onNodeWithText("Thành công: đã gỡ trạng thái buộc dừng").assertDoesNotExist()
        compose.onNodeWithText("Chưa rõ kết quả: hãy kiểm tra lại hoặc xem kết quả lần trước").assertExists()
        compose.onNodeWithText("Xem kết quả lần trước").assertIsEnabled()
    }
}
