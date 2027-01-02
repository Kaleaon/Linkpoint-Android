package app.linkpoint.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.ui.LinkpointWindowClass
import app.linkpoint.viewer.ui.SplitCockpitPane
import java.util.Locale

/**
 * Coordinates launching and focusing tear-off [CompanionPaneActivity] OS windows from
 * `AdaptiveSplitCockpitPane` and `FloaterWindowFrame`.
 */
object CompanionWindowLauncher {
    /**
     * Returns `true` when the current window / device posture supports popping out tool panes
     * into independent OS windows (tablets, foldables, ChromeOS, DeX, or active multi-window).
     * Returns `false` on compact phone screens where multi-window is unavailable so the header
     * stays uncluttered.
     */
    fun canPopOutCompanionWindow(
        windowClass: LinkpointWindowClass,
        isInMultiWindowMode: Boolean = false,
    ): Boolean = !windowClass.isCompactPhone || isInMultiWindowMode

    /** Returns `true` when [context] is hosted in an [Activity] currently in multi-window mode. */
    fun isHostInMultiWindowMode(context: Context?): Boolean {
        val activity = context?.findHostActivity() ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            activity.isInMultiWindowMode
        } else {
            false
        }
    }

    /**
     * Returns `true` when launching adjacent via [Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT] is
     * appropriate (multi-window capable large screen or active split-screen / freeform mode).
     */
    fun shouldLaunchAdjacent(
        windowClass: LinkpointWindowClass,
        isInMultiWindowMode: Boolean = false,
    ): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
        canPopOutCompanionWindow(windowClass = windowClass, isInMultiWindowMode = isInMultiWindowMode)

    /** Maps a desktop floater [panelId] to its corresponding tear-off [SplitCockpitPane], if any. */
    fun resolveSplitCockpitPaneForFloaterPanel(panelId: String): SplitCockpitPane? = when (panelId) {
        "chat" -> SplitCockpitPane.CHAT
        "friends" -> SplitCockpitPane.PEOPLE
        "inventory" -> SplitCockpitPane.INVENTORY
        "map" -> SplitCockpitPane.MAP
        "search" -> SplitCockpitPane.SEARCH
        "outfits" -> SplitCockpitPane.OUTFITS
        "objects", "area_search" -> SplitCockpitPane.OBJECTS
        "parcel" -> SplitCockpitPane.PARCEL
        "sound" -> SplitCockpitPane.SOUND
        else -> if (LpLayoutModel.isInventoryPanelId(panelId)) SplitCockpitPane.INVENTORY else null
    }

    /** Reverse mapping from a [SplitCockpitPane] to its canonical desktop floater panel ID. */
    fun resolveFloaterPanelIdForSplitCockpitPane(pane: SplitCockpitPane): String? = when (pane) {
        SplitCockpitPane.CHAT -> "chat"
        SplitCockpitPane.PEOPLE -> "friends"
        SplitCockpitPane.INVENTORY -> "inventory"
        SplitCockpitPane.MAP -> "map"
        SplitCockpitPane.SEARCH -> "search"
        SplitCockpitPane.OUTFITS -> "outfits"
        SplitCockpitPane.OBJECTS -> "objects"
        SplitCockpitPane.PARCEL -> "parcel"
        SplitCockpitPane.SOUND -> null
    }

    /** Builds the explicit multi-window document launch [Intent] for [pane]. */
    fun buildLaunchIntent(
        context: Context,
        pane: SplitCockpitPane,
        launchAdjacent: Boolean = true,
    ): Intent = Intent(context, CompanionPaneActivity::class.java).apply {
        action = CompanionPaneActivity.ACTION_OPEN_COMPANION_PANE
        data = Uri.parse("linkpoint://companion-pane/${pane.name.lowercase(Locale.ROOT)}")
        putExtra(CompanionPaneActivity.EXTRA_PANE_KEY, pane.name)
        var launchFlags = Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK
        if (launchAdjacent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            launchFlags = launchFlags or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT
        }
        if (context !is Activity) {
            launchFlags = launchFlags or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        flags = launchFlags
    }

    /**
     * Focuses an existing [CompanionPaneActivity] for [pane] if already open in
     * [ViewerHost.companionWindowRegistry]; otherwise launches a new companion window task.
     *
     * Returns `true` if focused or launched cleanly.
     */
    fun openOrFocusPane(
        context: Context,
        host: ViewerHost,
        pane: SplitCockpitPane,
        launchAdjacent: Boolean = true,
    ): Boolean {
        if (host.companionWindowRegistry.focusExisting(pane.name)) {
            return true
        }
        val intent = buildLaunchIntent(
            context = context,
            pane = pane,
            launchAdjacent = launchAdjacent,
        )
        return runCatching {
            context.startActivity(intent)
        }.isSuccess
    }
}

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext?.findHostActivity()
    else -> null
}
