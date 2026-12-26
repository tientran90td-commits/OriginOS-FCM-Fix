package io.github.originosfcmguardian.fcm

import android.content.ComponentName
import android.content.Context
import android.content.Intent

internal const val GMS_DIAGNOSTICS_PACKAGE = "com.google.android.gms"
internal const val GMS_DIAGNOSTICS_ACTIVITY = "com.google.android.gms.gcm.GcmDiagnostics"
internal const val GMS_DIAGNOSTICS_UNAVAILABLE = "Không mở được FCM Diagnostics: Dịch vụ Google Play không có trang này hoặc không cho truy cập."

/** One explicit Activity attempt only: no shell fallback, broadcast or reconnection. */
internal fun attemptGmsDiagnostics(start: (String, String) -> Unit): Boolean = try {
    start(GMS_DIAGNOSTICS_PACKAGE, GMS_DIAGNOSTICS_ACTIVITY)
    true
} catch (_: RuntimeException) {
    // Includes ActivityNotFoundException and SecurityException; never expose exception details.
    false
}

internal fun openGmsDiagnostics(context: Context): Boolean = attemptGmsDiagnostics { packageName, className ->
    context.startActivity(Intent().setComponent(ComponentName(packageName, className)))
}
