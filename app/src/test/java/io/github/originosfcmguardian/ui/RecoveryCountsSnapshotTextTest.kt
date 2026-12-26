package io.github.originosfcmguardian.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryCountsSnapshotTextTest {
    @Test fun countsRetainTheCalculationDateAndZoneAcrossMidnight() {
        val savedAt = java.time.Instant.parse("2026-10-06T15:59:00Z").toEpochMilli()
        assertEquals("更新于 10-06 23:59", recoveryCountsSnapshotText(savedAt, "Asia/Shanghai"))
        assertEquals("更新于 10-06 15:59", recoveryCountsSnapshotText(savedAt, "UTC"))
    }

    @Test fun missingOrInvalidCalculationTimeNeverLooksCurrent() {
        assertEquals("Chưa rõ thời điểm cập nhật", recoveryCountsSnapshotText(null, "UTC"))
        assertEquals("Chưa rõ thời điểm cập nhật", recoveryCountsSnapshotText(1_000, null))
        assertEquals("Chưa rõ thời điểm cập nhật", recoveryCountsSnapshotText(1_000, "invalid-zone"))
    }
}
