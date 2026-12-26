package app.linkpoint.viewer.ui.qr

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

/** Abstraction for checking Google Play Services availability (injectable for unit tests). */
fun interface GmsAvailabilityChecker {
    fun isPlayServicesAvailable(context: Context): Boolean

    companion object {
        val Default: GmsAvailabilityChecker =
            GmsAvailabilityChecker { context ->
                runCatching {
                    GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) ==
                        ConnectionResult.SUCCESS
                }.getOrDefault(false)
            }
    }
}
