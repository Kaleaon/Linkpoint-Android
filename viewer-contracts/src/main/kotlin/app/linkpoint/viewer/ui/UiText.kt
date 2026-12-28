package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerResourceBridge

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

    fun asString(context: Context): String = when (this) {
        is DynamicString -> value

        is StringResource -> if (args.isEmpty()) {
            ViewerResourceBridge.resolveStringById(context, resId)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            ViewerResourceBridge.resolveStringById(context, resId, *resolved.toTypedArray())
        }

        is PluralResource -> if (args.isEmpty()) {
            ViewerResourceBridge.resolvePluralById(context, resId, quantity)
        } else {
            val resolved = args.map { arg -> if (arg is UiText) arg.asString(context) else arg }
            ViewerResourceBridge.resolvePluralById(context, resId, quantity, *resolved.toTypedArray())
        }
    }
}
