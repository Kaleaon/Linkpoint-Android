package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource

internal sealed interface LocalizedMessageSpec

internal data class LocalizedStringSpec(
    @param:StringRes val resId: Int,
    val args: List<Any> = emptyList(),
) : LocalizedMessageSpec

internal data class LocalizedPluralSpec(
    @param:PluralsRes val resId: Int,
    val quantity: Int,
    val args: List<Any> = listOf(quantity),
) : LocalizedMessageSpec

internal fun LocalizedMessageSpec.resolve(context: Context): String = when (this) {
    is LocalizedStringSpec ->
        if (args.isEmpty()) {
            context.getString(resId)
        } else {
            val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolve(context) else arg }
            context.getString(resId, *resolved.toTypedArray())
        }

    is LocalizedPluralSpec -> {
        val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolve(context) else arg }
        context.resources.getQuantityString(resId, quantity, *resolved.toTypedArray())
    }
}

@Composable
internal fun LocalizedMessageSpec.resolveComposable(): String = when (this) {
    is LocalizedStringSpec ->
        if (args.isEmpty()) {
            stringResource(resId)
        } else {
            val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolveComposable() else arg }
            stringResource(resId, *resolved.toTypedArray())
        }

    is LocalizedPluralSpec -> {
        val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolveComposable() else arg }
        pluralStringResource(resId, quantity, *resolved.toTypedArray())
    }
}
