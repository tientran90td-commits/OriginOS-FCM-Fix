package io.github.originosfcmguardian.autostart

import kotlinx.coroutines.CancellationException

enum class TargetStoppedStatus { NOT_CHECKED, STOPPED, NOT_STOPPED, UNKNOWN, IDENTITY_CHANGED }
enum class TargetStoppedReadFailure { TIMED_OUT, BUSY, FAILED }

data class TargetStoppedSnapshot(
    val status: TargetStoppedStatus = TargetStoppedStatus.NOT_CHECKED,
    val checkedAtEpochMillis: Long? = null,
    val readFailure: TargetStoppedReadFailure? = null,
) {
    val detail: String get() = when (status) {
        TargetStoppedStatus.NOT_CHECKED -> "Chưa đọc trạng thái buộc dừng của ứng dụng; bấm Kiểm tra lại để đọc"
        TargetStoppedStatus.STOPPED -> "Lúc đọc, ứng dụng đang bị buộc dừng nên có thể không nhận được thông báo khi chạy nền. Muốn nhận lại, hãy dùng nút khôi phục bên dưới nếu có; nếu không, hãy tự mở ứng dụng từ màn hình chính rồi quay lại kiểm tra. Nếu bạn cố ý dừng ứng dụng thì cứ giữ nguyên. Gỡ trạng thái này không đảm bảo thông báo sẽ về, và cũng không cần mở ứng dụng thường xuyên."
        TargetStoppedStatus.NOT_STOPPED -> "Lúc đọc, ứng dụng không bị buộc dừng; điều này không có nghĩa là ứng dụng đang chạy nền hay thông báo vẫn bình thường"
        TargetStoppedStatus.UNKNOWN -> "Chưa rõ trạng thái buộc dừng: không thấy ứng dụng, đọc lỗi hoặc không xác minh được nhận dạng; không thể coi là chưa bị dừng"
        TargetStoppedStatus.IDENTITY_CHANGED -> "Nhận dạng ứng dụng đã thay đổi; đã bỏ kết quả buộc dừng cũ, hãy chọn lại"
    }
}

internal data class TargetPackageSnapshot(
    val identity: SelectedTargetIdentity,
    val stopped: Boolean,
    val signing: TargetSigningEvidence? = null,
)

/** Both reads bind the flag to the full installation identity. This is not continuous observation. */
internal fun readTargetStoppedSnapshot(
    expected: SelectedTargetIdentity,
    read: () -> TargetPackageSnapshot?,
    now: () -> Long = System::currentTimeMillis,
): TargetStoppedSnapshot {
    fun unavailable() = TargetStoppedSnapshot(TargetStoppedStatus.UNKNOWN, now())
    return try {
        val first = read() ?: return unavailable()
        val second = read() ?: return unavailable()
        // Compare raw current identities before projecting either read to an older baseline.
        if (first.identity != second.identity || first.identityFor(expected) != expected ||
            second.identityFor(expected) != expected) {
            return TargetStoppedSnapshot(TargetStoppedStatus.IDENTITY_CHANGED, now())
        }
        TargetStoppedSnapshot(
            if (second.stopped) TargetStoppedStatus.STOPPED else TargetStoppedStatus.NOT_STOPPED,
            now(),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        unavailable()
    }
}

/** Never attach a late result to a replacement installation or a removed selection. */
internal fun List<SelectedTargetUiState>.withStoppedSnapshot(
    expected: SelectedTargetIdentity,
    snapshot: TargetStoppedSnapshot,
): List<SelectedTargetUiState> = map { target ->
    if (target.identity == expected) target.copy(stoppedSnapshot = snapshot) else target
}
