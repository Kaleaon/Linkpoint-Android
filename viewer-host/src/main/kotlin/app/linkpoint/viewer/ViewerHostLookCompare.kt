package app.linkpoint.viewer

fun ViewerHost.setCinematicLookBypass(active: Boolean) {
    val current = cinematicLookComparison.value
    if (current.bypassActive != active) {
        cinematicLookComparison.value = current.copy(bypassActive = active).sanitized()
    }
}

fun ViewerHost.setCinematicLookSplitWipeEnabled(enabled: Boolean) {
    val current = cinematicLookComparison.value
    if (current.splitWipeEnabled != enabled) {
        cinematicLookComparison.value = current.copy(splitWipeEnabled = enabled).sanitized()
    }
}

fun ViewerHost.setCinematicLookSplitRatio(ratio: Float) {
    val current = cinematicLookComparison.value
    val next = current.copy(splitRatio = ratio).sanitized()
    if (current.splitRatio != next.splitRatio) {
        cinematicLookComparison.value = next
    }
}

fun ViewerHost.pinCurrentLookAsReference(label: String? = null) {
    val current = cinematicLookComparison.value
    val activeLook = cinematicLook.value.sanitized()
    cinematicLookComparison.value = current.copy(
        referenceLook = activeLook,
        referenceLabel = label,
    ).sanitized()
}

fun ViewerHost.clearPinnedReferenceLook() {
    val current = cinematicLookComparison.value
    if (current.referenceLook != null || current.referenceLabel != null) {
        cinematicLookComparison.value = current.copy(
            referenceLook = null,
            referenceLabel = null,
        ).sanitized()
    }
}
