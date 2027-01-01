package app.linkpoint.viewer.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Resolves a localized string resource for [key] from `:app`'s resource catalog via
 * [ViewerResourceBridge], delegating to Compose's [stringResource] when `:app` has installed the
 * bridge (preserving full localization and configuration-change recomposition) and falling back to
 * [ViewerResourceBridge.getString] in standalone library unit tests where `:app` is absent.
 */
@Composable
@ReadOnlyComposable
fun viewerStringResource(key: ViewerHostStringKey): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.stringRes(key)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return stringResource(resId)
        }
    }
    return ViewerResourceBridge.getString(LocalContext.current, key)
}

@Composable
@ReadOnlyComposable
fun viewerStringResource(
    key: ViewerHostStringKey,
    vararg formatArgs: Any,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.stringRes(key)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return stringResource(resId, *formatArgs)
        }
    }
    return ViewerResourceBridge.getString(LocalContext.current, key, *formatArgs)
}

@Composable
@ReadOnlyComposable
fun viewerStringResource(
    name: String,
    fallbackText: String = name,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.stringResByName(name, fallbackText)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return stringResource(resId)
        }
    }
    return ViewerResourceBridge.getStringByName(LocalContext.current, name, fallbackText)
}

@Composable
@ReadOnlyComposable
fun viewerStringResource(
    name: String,
    fallbackText: String,
    vararg formatArgs: Any,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.stringResByName(name, fallbackText)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return stringResource(resId, *formatArgs)
        }
    }
    return ViewerResourceBridge.getStringByName(LocalContext.current, name, fallbackText, *formatArgs)
}

@Composable
@ReadOnlyComposable
fun viewerPluralStringResource(
    key: ViewerHostPluralKey,
    count: Int,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.pluralRes(key)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return pluralStringResource(resId, count)
        }
    }
    return ViewerResourceBridge.getQuantityString(LocalContext.current, key, count)
}

@Composable
@ReadOnlyComposable
fun viewerPluralStringResource(
    key: ViewerHostPluralKey,
    count: Int,
    vararg formatArgs: Any,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.pluralRes(key)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return pluralStringResource(resId, count, *formatArgs)
        }
    }
    return ViewerResourceBridge.getQuantityString(LocalContext.current, key, count, *formatArgs)
}

@Composable
@ReadOnlyComposable
fun viewerPluralStringResource(
    name: String,
    fallbackOne: String,
    fallbackOther: String,
    count: Int,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.pluralResByName(name, fallbackOne, fallbackOther)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return pluralStringResource(resId, count)
        }
    }
    return ViewerResourceBridge.getQuantityStringByName(LocalContext.current, name, fallbackOne, fallbackOther, count)
}

@Composable
@ReadOnlyComposable
fun viewerPluralStringResource(
    name: String,
    fallbackOne: String,
    fallbackOther: String,
    count: Int,
    vararg formatArgs: Any,
): String {
    if (ViewerResourceBridge.isInstalled) {
        val resId = ViewerResourceBridge.pluralResByName(name, fallbackOne, fallbackOther)
        if (resId != 0 && !ViewerResourceBridge.isSyntheticFallbackId(resId)) {
            return pluralStringResource(resId, count, *formatArgs)
        }
    }
    return ViewerResourceBridge.getQuantityStringByName(LocalContext.current, name, fallbackOne, fallbackOther, count, *formatArgs)
}
