package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerResourceBridge

sealed interface LocalizedMessageSpec

data class LocalizedStringSpec(
    @param:StringRes val resId: Int,
    val args: List<Any> = emptyList(),
) : LocalizedMessageSpec

data class LocalizedPluralSpec(
    @param:PluralsRes val resId: Int,
    val quantity: Int,
    val args: List<Any> = listOf(quantity),
) : LocalizedMessageSpec

fun LocalizedMessageSpec.resolve(context: Context): String = when (this) {
    is LocalizedStringSpec ->
        if (args.isEmpty()) {
            ViewerResourceBridge.resolveStringById(context, resId)
        } else {
            val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolve(context) else arg }
            ViewerResourceBridge.resolveStringById(context, resId, *resolved.toTypedArray())
        }

    is LocalizedPluralSpec -> {
        val resolved = args.map { arg -> if (arg is LocalizedMessageSpec) arg.resolve(context) else arg }
        ViewerResourceBridge.resolvePluralById(context, resId, quantity, *resolved.toTypedArray())
    }
}

@Composable
fun LocalizedMessageSpec.resolveComposable(): String = when (this) {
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
