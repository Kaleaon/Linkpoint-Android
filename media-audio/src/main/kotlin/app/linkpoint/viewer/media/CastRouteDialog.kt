package app.linkpoint.viewer.media

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import androidx.mediarouter.media.MediaRouteSelector
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.framework.CastContext

/**
 * Opens the AndroidX MediaRouter chooser or controller dialog for Google Cast routes.
 *
 * Hosted in `:media-audio` so `:app` does not depend directly on Google Cast / Media3 Cast SDKs.
 * The MediaRouter dialog classes extend `androidx.appcompat.app.AppCompatDialog`, which is a
 * runtime-only transitive dependency (not a compile dependency of this project), so they are
 * instantiated via reflection as [Dialog].
 */
fun showCastRouteDialog(
    context: Context,
    isConnected: Boolean,
) {
    val activity = context.findHostActivity() ?: return
    val _ = runCatching {
        if (isConnected) {
            val dialogClass = Class.forName("androidx.mediarouter.app.MediaRouteControllerDialog")
            val dialog = dialogClass
                .getConstructor(Context::class.java)
                .newInstance(activity) as Dialog
            dialog.show()
        } else {
            val selector = runCatching {
                CastContext.getSharedInstance()?.mergedSelector
            }.getOrNull() ?: MediaRouteSelector.Builder()
                .addControlCategory(
                    CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID,
                    ),
                )
                .build()
            val dialogClass = Class.forName("androidx.mediarouter.app.MediaRouteChooserDialog")
            val dialog = dialogClass
                .getConstructor(Context::class.java)
                .newInstance(activity) as Dialog
            dialogClass
                .getMethod("setRouteSelector", MediaRouteSelector::class.java)
                .invoke(dialog, selector)
            dialog.show()
        }
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}
