package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

/**
 * Context-free display text model for UI state, coordinators, and pure-Kotlin logic.
 *
 * - [StringResource] resolves an Android `@StringRes` with optional positional format arguments
 *   (including nested [UiText] values).
 * - [PluralResource] resolves an Android `@PluralsRes` using CLDR quantity rules for the active
 *   locale with optional positional format arguments (including nested [UiText] values).
 * - [DynamicString] wraps server-supplied text, user-generated names, or exception details and
 *   must not be used for static English UI prose.
 */
sealed interface UiText {
    data class StringResource(
        @param:StringRes val resId: Int,
        val args: List<Any> = emptyList(),
    ) : UiText {
        constructor(@StringRes resId: Int, vararg args: Any) : this(resId, args.toList())
    }

    data class PluralResource(
        @param:PluralsRes val resId: Int,
        val quantity: Int,
        val args: List<Any> = emptyList(),
    ) : UiText {
        constructor(
            @PluralsRes resId: Int,
            quantity: Int,
            vararg args: Any,
        ) : this(resId, quantity, args.toList())
    }

    data class DynamicString(val value: String) : UiText

    @Composable
    fun asString(): String = when (this) {
        is DynamicString -> value

        is StringResource -> if (args.isEmpty()) {
            stringResource(resId)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
            stringResource(resId, *resolved.toTypedArray())
        }

        is PluralResource -> if (args.isEmpty()) {
            pluralStringResource(resId, quantity)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString() else arg }
            pluralStringResource(resId, quantity, *resolved.toTypedArray())
        }
    }

    fun asString(context: Context): String = when (this) {
        is DynamicString -> value

        is StringResource -> if (args.isEmpty()) {
            context.getString(resId)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            context.getString(resId, *resolved.toTypedArray())
        }

        is PluralResource -> if (args.isEmpty()) {
            context.resources.getQuantityString(resId, quantity)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            context.resources.getQuantityString(resId, quantity, *resolved.toTypedArray())
        }
    }
}

/**
 * Safely launches an [ActivityResultLauncher], catching [ActivityNotFoundException] when the
 * device has no system document picker, photo picker, or target activity installed (for example on
 * XR headsets, minimal AOSP builds, or restricted work profiles).
 *
 * Unrelated runtime exceptions (such as [IllegalStateException] from an uninitialized launcher)
 * are intentionally not caught so programming bugs remain visible.
 *
 * @param input The input passed to [ActivityResultLauncher.launch].
 * @param onUnavailable Optional callback invoked when [ActivityNotFoundException] is caught.
 * @return `true` if [ActivityResultLauncher.launch] succeeded without throwing, or `false` if
 * [ActivityNotFoundException] was caught.
 */
fun <I> ActivityResultLauncher<I>.safeLaunch(
    input: I,
    onUnavailable: (ActivityNotFoundException) -> Unit = {},
): Boolean = try {
    launch(input)
    true
} catch (e: ActivityNotFoundException) {
    onUnavailable(e)
    false
}
