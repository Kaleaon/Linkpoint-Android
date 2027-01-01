// O1 layout-model core — Android port of the Windows bridge model.
// Pure-Kotlin dock / panel-registry / per-pack geometry model
// (mirror cycle 122 spec: hidden_files/MIRROR-C122-ANDROID-SPEC.md;
// Windows source: pc-seed app/src/main/kotlin/app/linkpoint/pc/layout/PcLayoutModel.kt
// at linkpoint-pc main 67d11c48; O5 switcher lives in LpLayoutPackSwitcher.kt).
// No Compose, no Android framework imports — pure data + pure functions
// over immutable state, so the vectors (LayoutPackSwitchTest A-O1-1..14)
// run as plain JVM unit tests.
//
// Android adaptations (C122 §1–§5, DIFFERENT PARAMETERS RULE):
// - Form factor is phone-first: a ~390-dp phone viewport is NARROW by the
//   720-dp breakpoint, so the narrow rule (§6 of the C122 spec) is the
//   DEFAULT Android path, not an edge case; tablets / foldables unfolded
//   (>= 720 dp) take the WIDE path.
// - Pack keys are strings and GEOMETRY is the authority. The model never
//   imports LayoutPacks (Compose-bound): all 21 registered packs carry
//   geometry records derived from pure-Kotlin LpLayoutPackDescriptors plus
//   explicit overrides for fixed bridge/standards contracts; unknown keys
//   still fail open to polished (O1 D-O1-10/D-O1-11).
// - chromeRects are Windows-identical (toolbar strip + minimap corner).
//   The Android bottom-dock rect is OWED (G-A-O5-1): Root.kt's bottomBar
//   is content-sized + navigationBarsPadding with no fixed dp height, so
//   no number is invented here; the render layer owns that measurement.
// - Palette keys validate against Palettes.ALL (pure Kotlin, theme).
// - Viewport is in dp; width/height < 1 clamp to 1 (same as the PC model).
package app.linkpoint.viewer.layout

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

/** Dock slots (O1 spec §3.1). BASE is the 3D world only; HIDDEN is a real slot. */
enum class LpDockSlot {
    TOP,
    BOTTOM,
    LEFT,
    RIGHT,
    FLOATING,
    HIDDEN,
    BASE,
}

/** The session window's content area, in dp. The shell supplies
 *  dp-converted size (the model is density-agnostic); width/height < 1 clamp to 1. */
data class LpViewport(val widthDp: Int, val heightDp: Int) {
    val width: Int get() = widthDp.coerceAtLeast(1)
    val height: Int get() = heightDp.coerceAtLeast(1)
}

/** A viewport-relative rectangle in dp. */
data class LpRect(val xDp: Int, val yDp: Int, val widthDp: Int, val heightDp: Int)

/** Viewport class (O1 spec §3.2): WIDE >= 720 dp, NARROW below. */
enum class LpViewportClass { WIDE, NARROW }

/** One registry entry (O1 spec §4.1). */
data class LpPanelDef(
    val id: String,
    val code: String?,
    val title: String,
    @param:StringRes val titleRes: Int,
    val defaultSlot: LpDockSlot,
    val allowedSlots: Set<LpDockSlot>,
    val defaultOpen: Boolean,
    val minWidthDp: Int,
    val minHeightDp: Int,
    val canFloat: Boolean,
    val canClose: Boolean,
    val canMinimise: Boolean,
    val bridgeExtra: Boolean,
)

/** Per-panel state. prevSlot/prevFloatRectDp remember where a closed
 *  panel lived so reopening restores it (A-O1-3); they are null while
 *  the panel is open. minimised collapses the panel to its slot's
 *  48-dp header strip (O1 spec §8 note). */
data class LpPanelState(
    val open: Boolean,
    val slot: LpDockSlot,
    val widthDp: Int,
    val heightDp: Int,
    val floatRectDp: LpRect?,
    val stackIndex: Int,
    val minimised: Boolean = false,
    val prevSlot: LpDockSlot? = null,
    val prevFloatRectDp: LpRect? = null,
    val shaded: Boolean = false,
)

/** Whole-layout state. Zen never mutates panels: when zen is true the
 *  dock state is intact but hidden, so toggling Zen twice round-trips
 *  to the identical state by construction (A-O1-9). */
data class LpLayoutState(
    val packKey: String,
    val paletteKey: String,
    val zen: Boolean,
    val panels: Map<String, LpPanelState>,
    val viewport: LpViewport,
)

/** Per-pack geometry record (O1 spec §5.1). minMetadataDp is the terminal
 *  pack's 12-unit metadata floor; 0 for the other packs. */
data class LpPackGeometry(
    val packKey: String,
    val dockRailWidthDp: Int,
    val dockBarHeightDp: Int,
    val chatBarHeightDp: Int,
    val toolbarHeightDp: Int,
    val minimapSizeDp: Int,
    val panelGapDp: Int,
    val floatingDefaultWidthDp: Int,
    val floatingDefaultHeightDp: Int,
    val sideDockMinWidthDp: Int,
    val sideDockMaxWidthDp: Int,
    val zenHidesChrome: Boolean,
    val minMetadataDp: Int = 0,
)

/**
 * O1 layout model. Holds the registry + per-pack geometry and exposes
 * the pure functions of O1 spec §8. Every function returns a new state;
 * the model holds no mutable layout state of its own.
 *
 * CORRECTION (O1 spec §9, carried from the Windows model): the >= 0.85
 * unobstructed-fraction budget (D-O1-1) is NOT attainable with the spec's
 * own default-open set + geometry — toolbar (1920x56) + chat bar
 * (1920x120) alone cover 16.3% of the viewport, and Friends + Radar at
 * 320 dp each bring the default to 44.2% covered (fraction 0.558). The
 * model computes the fraction exactly per §2 (union area, chrome
 * counted); A-O1-1 asserts the true measured value and records the 0.85
 * shortfall as an open decision (G-O1-2: the 85% number is
 * mobile-stated; Joe/design own the desktop number AND the Android
 * number). Nothing here fudges the geometry to hit the threshold.
 */
object LpLayoutModel {

    /** The >=85% unobstructed budget (O1 spec D-O1-1). It constrains the
     *  DEFAULT layout, never the user (D-O1-2); see the file header for
     *  why the current default does not meet it. */
    const val MIN_UNOBSTRUCTED_FRACTION = 0.85f

    /** Minimum interaction target (O1 spec §2): 48 dp of clickable chrome. */
    const val HEADER_STRIP_DP = 48

    /** Narrow-viewport breakpoint (O1 spec §3.2): below 720 dp is NARROW. */
    const val NARROW_BREAKPOINT_DP = 720

    /** Minimum world width the narrow rule protects (Windows Session 360):
     *  when the two side-dock minima plus this exceed the viewport width,
     *  the RIGHT dock's panels move to FLOATING rather than clipping
     *  content (O1 spec §3.2). */
    const val MIN_WORLD_WIDTH_DP = 240

    /** Cascade step for floating rects created by the narrow rule, so
     *  overflowed panels do not land exactly on top of each other. */
    const val FLOAT_CASCADE_DP = 24

    /** Minimum floating window width in dp (Desktop window-manager contract). */
    const val MIN_FLOATER_WIDTH_DP = 216

    /** Minimum floating window height in dp (Desktop window-manager contract). */
    const val MIN_FLOATER_HEIGHT_DP = 96

    /** Default shaded title bar height in dp (matches `DesktopAdaptation.DEFAULT`). */
    const val DEFAULT_SHADED_HEADER_HEIGHT_DP = 26

    /** Primary inventory panel id in [REGISTRY]. */
    const val INVENTORY_PANEL_ID = "inventory"

    /** Prefix for transient secondary desktop inventory floater ids (`inventory#2`..`inventory#4`). */
    const val SECONDARY_INVENTORY_PANEL_PREFIX = "inventory#"

    /** Maximum concurrent floating inventory windows allowed in desktop mode. */
    const val MAX_INVENTORY_FLOATERS = 4

    /** Returns `1` for `"inventory"`, `2..MAX_INVENTORY_FLOATERS` for valid secondary ids, or `null`. */
    fun inventoryInstanceNumber(id: String): Int? {
        if (id == INVENTORY_PANEL_ID) return 1
        if (!id.startsWith(SECONDARY_INVENTORY_PANEL_PREFIX)) return null
        val parsed = id.removePrefix(SECONDARY_INVENTORY_PANEL_PREFIX).toIntOrNull() ?: return null
        return parsed.takeIf { it in 2..MAX_INVENTORY_FLOATERS }
    }

    /** True when [id] is a valid transient secondary inventory floater (`inventory#2`..`inventory#4`). */
    fun isSecondaryInventoryPanelId(id: String): Boolean = (inventoryInstanceNumber(id) ?: 0) >= 2

    /** True when [id] is either the primary `"inventory"` panel or a valid secondary inventory floater. */
    fun isInventoryPanelId(id: String): Boolean = inventoryInstanceNumber(id) != null

    /** Builds a transient secondary inventory panel id for [instanceNumber] in `2..MAX_INVENTORY_FLOATERS`. */
    fun secondaryInventoryPanelId(instanceNumber: Int): String {
        require(instanceNumber in 2..MAX_INVENTORY_FLOATERS) {
            "Secondary inventory instance must be in 2..$MAX_INVENTORY_FLOATERS, got $instanceNumber"
        }
        return "$SECONDARY_INVENTORY_PANEL_PREFIX$instanceNumber"
    }

    /** Open visible inventory panel ids in [state], ordered by instance number (`1..MAX_INVENTORY_FLOATERS`). */
    fun openInventoryFloaterIds(state: LpLayoutState): List<String> = state.panels
        .asSequence()
        .filter { (id, panel) ->
            isInventoryPanelId(id) && panel.open && panel.slot != LpDockSlot.HIDDEN
        }
        .map { it.key }
        .sortedBy { inventoryInstanceNumber(it) ?: Int.MAX_VALUE }
        .toList()

    /** Returns the next available secondary inventory panel id (`inventory#2..#4`), or `null` at cap. */
    fun nextSecondaryInventoryPanelId(state: LpLayoutState): String? {
        if (openInventoryFloaterIds(state).size >= MAX_INVENTORY_FLOATERS) return null
        return (2..MAX_INVENTORY_FLOATERS)
            .asSequence()
            .map { secondaryInventoryPanelId(it) }
            .firstOrNull { candidate -> state.panels[candidate]?.open != true }
    }

    // ---- Registry (O1 spec §4.2 — the 22 design screens) ----

    private fun sideDef(
        id: String,
        code: String,
        title: String,
        @StringRes titleRes: Int,
        defaultSlot: LpDockSlot,
        defaultOpen: Boolean,
        allowed: Set<LpDockSlot> = setOf(
            LpDockSlot.LEFT,
            LpDockSlot.RIGHT,
            LpDockSlot.FLOATING,
            LpDockSlot.HIDDEN,
        ),
    ) = LpPanelDef(
        id = id, code = code, title = title, titleRes = titleRes, defaultSlot = defaultSlot,
        allowedSlots = allowed, defaultOpen = defaultOpen,
        minWidthDp = 0, minHeightDp = 0, canFloat = true, canClose = true,
        canMinimise = true, bridgeExtra = false,
    )

    private fun extraDef(
        id: String,
        title: String,
        @StringRes titleRes: Int,
    ) = LpPanelDef(
        id = id, code = null, title = title, titleRes = titleRes, defaultSlot = LpDockSlot.FLOATING,
        allowedSlots = setOf(
            LpDockSlot.LEFT,
            LpDockSlot.RIGHT,
            LpDockSlot.FLOATING,
            LpDockSlot.HIDDEN,
        ),
        defaultOpen = false, minWidthDp = 0, minHeightDp = 0, canFloat = true,
        canClose = true, canMinimise = true, bridgeExtra = true,
    )

    /** The single source of which panels exist (O1 spec §4). world_3d is
     *  the only BASE entry (D-O1-3); LOGIN is not registered (D-O1-4);
     *  NEARBY is an alias view of RADAR, not a panel (O1 spec §4.3).
     *  Slot → Compose surface mapping is C122 §3; the registry is 32
     *  entries on every platform (A-O1-10). */
    val REGISTRY: List<LpPanelDef> = listOf(
        LpPanelDef(
            id = "world_3d", code = "1010", title = "3D VIEW", titleRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_WORLD_RAIL),
            defaultSlot = LpDockSlot.BASE, allowedSlots = setOf(LpDockSlot.BASE),
            defaultOpen = true, minWidthDp = 0, minHeightDp = 0,
            canFloat = false, canClose = false, canMinimise = false,
            bridgeExtra = false,
        ),
        sideDef("radar", "1020", "RADAR", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_RADAR), LpDockSlot.RIGHT, true),
        sideDef("map", "1030", "MAP", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MAP), LpDockSlot.RIGHT, false),
        sideDef("teleport", "1040", "TELEPORT", ViewerResourceBridge.stringRes(ViewerHostStringKey.MORE_TELEPORT_LABEL), LpDockSlot.FLOATING, false),
        sideDef("parcel", "1050", "PARCEL", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PARCEL), LpDockSlot.FLOATING, false),
        sideDef("objects", "1060", "OBJECTS", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS), LpDockSlot.RIGHT, false),
        LpPanelDef(
            id = "chat", code = "2010", title = "CHAT", titleRes = ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_CHAT),
            defaultSlot = LpDockSlot.BOTTOM,
            allowedSlots = setOf(
                LpDockSlot.BOTTOM,
                LpDockSlot.LEFT,
                LpDockSlot.RIGHT,
                LpDockSlot.FLOATING,
                LpDockSlot.HIDDEN,
            ),
            defaultOpen = true, minWidthDp = 0, minHeightDp = 0,
            canFloat = true, canClose = false, canMinimise = true,
            bridgeExtra = false,
        ),
        sideDef("friends", "2020", "FRIENDS", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_FRIENDS), LpDockSlot.LEFT, true),
        sideDef("groups", "2030", "GROUPS", ViewerResourceBridge.stringRes(ViewerHostStringKey.MORE_GROUPS_LABEL), LpDockSlot.LEFT, false),
        sideDef("notices", "2040", "NOTICES", ViewerResourceBridge.stringRes(ViewerHostStringKey.MORE_NOTICES_LABEL), LpDockSlot.LEFT, false),
        sideDef("mute_list", "2050", "MUTE LIST", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MUTE_LIST), LpDockSlot.HIDDEN, false),
        sideDef("inventory", "3010", "INVENTORY", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY), LpDockSlot.RIGHT, false),
        sideDef("outfits", "3020", "OUTFITS", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS), LpDockSlot.RIGHT, false),
        sideDef("profile", "3030", "PROFILE", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_PROFILE), LpDockSlot.FLOATING, false),
        sideDef("transactions", "3040", "TRANSACTIONS", ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_TRANSACTIONS), LpDockSlot.FLOATING, false),
        sideDef("search", "4020", "SEARCH", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SEARCH), LpDockSlot.FLOATING, false),
        sideDef("settings", "4030", "SETTINGS", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_LOGIN_SETTINGS), LpDockSlot.FLOATING, false),
        sideDef("cache", "5010", "CACHE", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SUBVIEW_CACHE), LpDockSlot.HIDDEN, false),
        sideDef("diagnostics", "5020", "DIAGNOSTICS", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_DIAGNOSTICS), LpDockSlot.HIDDEN, false),
        sideDef("offline_grid", "5030", "OFFLINE GRID", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_OFFLINE_GRID), LpDockSlot.HIDDEN, false),
        sideDef("grid_console", "5040", "GRID CONSOLE", ViewerResourceBridge.stringRes(ViewerHostStringKey.DEST_GRID_CONSOLE_TITLE), LpDockSlot.HIDDEN, false),
        // Bridge extras (O1 spec §4.3): no design screen, code stays null.
        extraDef("area_search", "AREA SEARCH", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_AREA_SEARCH)),
        extraDef("blacklist", "BLACKLIST", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_BLACKLIST)),
        extraDef("animation_override", "ANIMATION OVERRIDE", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_ANIMATION_OVERRIDE)),
        extraDef("poser", "POSER", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_POSER)),
        extraDef("photo_tools", "PHOTO TOOLS", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_PHOTO_TOOLS)),
        extraDef("material_editor", "MATERIAL EDITOR", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_MATERIAL_EDITOR)),
        extraDef("automation", "AUTOMATION", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_AUTOMATION)),
        extraDef("text_mode", "TEXT MODE", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_TEXT_MODE)),
        extraDef("camera", "CAMERA", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_CAMERA)),
        extraDef("voice", "VOICE", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_VOICE)),
        extraDef("offers", "OFFERS", ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_DESKTOP_PANEL_OFFERS)),
    )

    /** Registry lookup by id, including transient secondary inventory floaters (`inventory#2..#4`). */
    fun def(id: String): LpPanelDef? {
        REGISTRY.firstOrNull { it.id == id }?.let { return it }
        val instanceNumber = inventoryInstanceNumber(id)?.takeIf { it >= 2 } ?: return null
        val base = REGISTRY.firstOrNull { it.id == INVENTORY_PANEL_ID } ?: return null
        return base.copy(
            id = id,
            title = "INVENTORY #$instanceNumber",
            defaultSlot = LpDockSlot.FLOATING,
            allowedSlots = setOf(LpDockSlot.FLOATING, LpDockSlot.HIDDEN),
            defaultOpen = false,
        )
    }

    // ---- Per-pack geometry (O1 spec §5.2 + 21-pack descriptor derivation) ----
    // Derived from pure-Kotlin LpLayoutPackDescriptors with explicit overrides
    // preserving the 6 bridge packs verbatim (including [S] lcars rail 76 /
    // gap 4 and terminal minMetadataDp 12).

    val GEOMETRY: Map<String, LpPackGeometry> = LpLayoutPackDescriptors.buildGeometryMap()

    /** The default pack key (polished). Unknown pack keys resolve here,
     *  never to a missing record. */
    const val DEFAULT_PACK_KEY = "polished"

    /** Geometry for a pack key or canonical alias; unknown keys resolve to
     *  the polished default (O1 D-O1-10/D-O1-11 — the model never throws). */
    fun geometryFor(packKey: String): LpPackGeometry = GEOMETRY[resolvedPackKey(packKey)] ?: GEOMETRY[DEFAULT_PACK_KEY]!!

    /** True when [packKey] (after trimming, lowercasing, and canonical alias
     *  normalization) matches a registered pack in [GEOMETRY]. */
    fun isKnownPackKey(packKey: String): Boolean {
        val normalized = packKey.trim().lowercase()
        if (normalized.isEmpty()) return false
        val canonical = LpLayoutPackDescriptors.ALIASES[normalized] ?: normalized
        return GEOMETRY.containsKey(canonical)
    }

    /** Resolved pack key for a key, canonical alias, or unknown value
     *  (O1 D-O1-10). All 21 packs and their canonical aliases resolve to their
     *  registered key; only unknown keys fall back to polished. */
    fun resolvedPackKey(packKey: String): String {
        val normalized = packKey.trim().lowercase()
        if (normalized.isEmpty()) return DEFAULT_PACK_KEY
        val canonical = LpLayoutPackDescriptors.ALIASES[normalized] ?: normalized
        return if (GEOMETRY.containsKey(canonical)) canonical else DEFAULT_PACK_KEY
    }

    /** Resolved palette key (A-O1-2): a known key is adopted; an
     *  unknown key leaves the current palette unchanged — palette is
     *  orthogonal to layout, the loader never clobbers it. */
    fun resolvedPaletteKey(paletteKey: String?, currentPaletteKey: String): String {
        val key = paletteKey?.takeIf { it.isNotBlank() } ?: return currentPaletteKey
        return if (ViewerResourceBridge.isKnownPaletteKey(key)) key else currentPaletteKey
    }

    // ---- Viewport ----

    fun viewportClass(viewport: LpViewport): LpViewportClass = if (viewport.width >= NARROW_BREAKPOINT_DP) {
        LpViewportClass.WIDE
    } else {
        LpViewportClass.NARROW
    }

    // ---- State construction ----

    /** Fresh default state for a pack (O1 D-O1-8/D-O1-10: unknown pack key
     *  falls back to polished). Applies the narrow rule when the
     *  viewport is NARROW — on a phone this floats the RIGHT dock. */
    fun defaultState(packKey: String, viewport: LpViewport): LpLayoutState = applyNarrowRule(defaultStateUnclamped(packKey, viewport))

    /** Unclamped canonical default state for a pack, preserving desktop dock slots
     *  (including `RIGHT`) and default sizes without running [applyNarrowRule]. */
    fun defaultStateUnclamped(packKey: String, viewport: LpViewport): LpLayoutState {
        val key = resolvedPackKey(packKey)
        val geometry = geometryFor(key)
        val panels = REGISTRY.associate { panelDef ->
            val state = defaultPanelState(panelDef, geometry, viewport)
            panelDef.id to state
        }
        return LpLayoutState(
            packKey = key,
            paletteKey = "ink",
            zen = false,
            panels = panels,
            viewport = viewport,
        )
    }

    private fun defaultPanelState(
        panelDef: LpPanelDef,
        geometry: LpPackGeometry,
        viewport: LpViewport,
    ): LpPanelState {
        if (panelDef.id == "world_3d") {
            return LpPanelState(
                open = true,
                slot = LpDockSlot.BASE,
                widthDp = 0,
                heightDp = 0,
                floatRectDp = null,
                stackIndex = 0,
            )
        }
        val size = defaultSizeFor(panelDef, geometry)
        // Canonical closed representation (A-O1-6): a closed panel's
        // slot is HIDDEN and it carries no float rect — the same shape
        // closePanel produces — so the persistence round-trip is exact.
        // Its default slot lives in the def for reopening.
        val rect = if (panelDef.defaultOpen && panelDef.defaultSlot == LpDockSlot.FLOATING) {
            centredFloatRect(size.first, size.second, viewport)
        } else {
            null
        }
        return LpPanelState(
            open = panelDef.defaultOpen,
            slot = if (panelDef.defaultOpen) panelDef.defaultSlot else LpDockSlot.HIDDEN,
            widthDp = size.first,
            heightDp = size.second,
            floatRectDp = rect,
            stackIndex = 0,
        )
    }

    /** Dock width for a side slot under a pack, clamped to the pack's
     *  min/max (the lcars 76-dp frame rail clamps up to the 240-dp
     *  minimum — stored widths always equal rendered widths). */
    fun sideDockWidth(geometry: LpPackGeometry): Int = geometry.dockRailWidthDp.coerceIn(
        geometry.sideDockMinWidthDp,
        geometry.sideDockMaxWidthDp,
    )

    /** Optional wide-tablet start-rail width override in dp for [packKey], or `null` if none. */
    fun wideTabletRailWidthDp(packKey: String): Int? = LpLayoutPackDescriptors.wideTabletRailWidthDp(packKey)

    /** Default (width, height) for a panel in a slot under a pack:
     *  side docks take the pack rail width, the chat bar its height,
     *  floating panels the pack's floating default size. */
    fun defaultSizeFor(panelDef: LpPanelDef, geometry: LpPackGeometry): Pair<Int, Int> = when (panelDef.defaultSlot) {
        LpDockSlot.LEFT, LpDockSlot.RIGHT ->
            sideDockWidth(geometry) to 0

        LpDockSlot.BOTTOM ->
            0 to geometry.chatBarHeightDp

        LpDockSlot.TOP ->
            0 to geometry.dockBarHeightDp

        LpDockSlot.FLOATING ->
            geometry.floatingDefaultWidthDp to geometry.floatingDefaultHeightDp

        else -> 0 to 0
    }

    private fun centredFloatRect(widthDp: Int, heightDp: Int, viewport: LpViewport): LpRect {
        val w = widthDp.coerceAtMost(viewport.width)
        val h = heightDp.coerceAtMost(viewport.height)
        return LpRect(
            xDp = ((viewport.width - w) / 2).coerceAtLeast(0),
            yDp = ((viewport.height - h) / 2).coerceAtLeast(0),
            widthDp = w,
            heightDp = h,
        )
    }

    /** Clamp a floating rect fully inside the viewport; a rect larger
     *  than the viewport shrinks to it (A-O1-13). When [effectiveHeightDp]
     *  is smaller than `rect.heightDp` (e.g. a shaded title bar), `yDp` is
     *  clamped against the visible height while preserving `heightDp`. */
    fun clampFloatRect(
        rect: LpRect,
        viewport: LpViewport,
        effectiveHeightDp: Int = rect.heightDp,
    ): LpRect {
        val w = rect.widthDp.coerceIn(1, viewport.width)
        val h = rect.heightDp.coerceIn(1, viewport.height)
        val clampedEffectiveH = effectiveHeightDp.coerceIn(1, viewport.height)
        return LpRect(
            xDp = rect.xDp.coerceIn(0, (viewport.width - w).coerceAtLeast(0)),
            yDp = rect.yDp.coerceIn(0, (viewport.height - clampedEffectiveH).coerceAtLeast(0)),
            widthDp = w,
            heightDp = h,
        )
    }

    /** Enforces minimum floater dimensions ([MIN_FLOATER_WIDTH_DP] x [MIN_FLOATER_HEIGHT_DP],
     *  capped by the live [viewport]) and clamps the resulting rectangle inside [viewport]
     *  using [clampFloatRect]. When [shaded] is true, vertical clamping uses [headerHeightDp]
     *  while preserving the unshaded `heightDp`. */
    fun enforceFloaterRect(
        rect: LpRect,
        viewport: LpViewport,
        shaded: Boolean = false,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpRect {
        val minW = MIN_FLOATER_WIDTH_DP.coerceAtMost(viewport.width)
        val minH = MIN_FLOATER_HEIGHT_DP.coerceAtMost(viewport.height)
        val sized = rect.copy(
            widthDp = rect.widthDp.coerceAtLeast(minW),
            heightDp = rect.heightDp.coerceAtLeast(minH),
        )
        val effectiveHeightDp = if (shaded) headerHeightDp.coerceAtLeast(1) else sized.heightDp
        return clampFloatRect(sized, viewport, effectiveHeightDp = effectiveHeightDp)
    }

    /** Pure viewport projection: derives a display [LpLayoutState] for [viewport] from an
     *  unclamped [canonical] layout state and transient [shadedPanels] without mutating the
     *  canonical geometry. Applies [applyNarrowRule] and clamps open floating rectangles via
     *  [enforceFloaterRect]. */
    fun projectToViewport(
        canonical: LpLayoutState,
        viewport: LpViewport,
        shadedPanels: Set<String> = emptySet(),
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState {
        val normalized = LpViewport(viewport.width, viewport.height)
        val narrowed = applyNarrowRule(canonical.copy(viewport = normalized))
        var changed = false
        val projectedPanels = narrowed.panels.mapValues { (panelId, panelState) ->
            val rect = panelState.floatRectDp
            if (panelState.open && panelState.slot == LpDockSlot.FLOATING && rect != null) {
                val clamped = enforceFloaterRect(
                    rect = rect,
                    viewport = normalized,
                    shaded = panelState.shaded || panelId in shadedPanels,
                    headerHeightDp = headerHeightDp,
                )
                if (
                    clamped != rect ||
                    panelState.widthDp != clamped.widthDp ||
                    panelState.heightDp != clamped.heightDp
                ) {
                    changed = true
                    panelState.copy(
                        widthDp = clamped.widthDp,
                        heightDp = clamped.heightDp,
                        floatRectDp = clamped,
                    )
                } else {
                    panelState
                }
            } else {
                panelState
            }
        }
        return if (changed) narrowed.copy(panels = projectedPanels) else narrowed
    }

    // ---- Panel operations (all return a new state) ----

    /** Open a panel: a HIDDEN panel restores its previous slot and
     *  floating rect (A-O1-3); an already-open panel is unchanged. */
    fun openPanel(state: LpLayoutState, id: String): LpLayoutState {
        val panelDef = def(id) ?: return state
        val current = state.panels[id] ?: return state
        if (current.open) return state
        val slot = current.prevSlot ?: panelDef.defaultSlot
        val rect = if (slot == LpDockSlot.FLOATING) {
            current.prevFloatRectDp
                ?: centredFloatRect(
                    state.geometry().floatingDefaultWidthDp,
                    state.geometry().floatingDefaultHeightDp,
                    state.viewport,
                )
        } else {
            null
        }
        val size = if (slot == LpDockSlot.FLOATING && rect != null) {
            rect.widthDp to rect.heightDp
        } else {
            defaultSizeFor(panelDef.copy(defaultSlot = slot), state.geometry())
        }
        return state.copy(
            panels = state.panels + (
                id to current.copy(
                    open = true,
                    slot = slot,
                    widthDp = size.first,
                    heightDp = size.second,
                    floatRectDp = rect,
                    minimised = false,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
    }

    /** Close a panel: moves it to HIDDEN, keeps its placement for
     *  reopen (A-O1-3). Permanent chrome (canClose == false) and
     *  world_3d never close. Transient secondary inventory floaters
     *  are removed from [LpLayoutState.panels] on close. */
    fun closePanel(state: LpLayoutState, id: String): LpLayoutState {
        val panelDef = def(id) ?: return state
        val current = state.panels[id] ?: return state
        if (!panelDef.canClose || !current.open) return state
        if (isSecondaryInventoryPanelId(id)) {
            return state.copy(panels = state.panels - id)
        }
        return state.copy(
            panels = state.panels + (
                id to current.copy(
                    open = false,
                    slot = LpDockSlot.HIDDEN,
                    floatRectDp = null,
                    minimised = false,
                    shaded = false,
                    prevSlot = current.slot,
                    prevFloatRectDp = current.floatRectDp,
                )
                ),
        )
    }

    /** Minimise: collapses to the slot's 48-dp header strip; the panel
     *  stays open and un-minimise restores the full size (A-O1-5). */
    fun minimisePanel(state: LpLayoutState, id: String): LpLayoutState {
        val panelDef = def(id) ?: return state
        val current = state.panels[id] ?: return state
        if (!panelDef.canMinimise || !current.open || current.minimised) return state
        return state.copy(
            panels = state.panels + (id to current.copy(minimised = true)),
        )
    }

    /** Un-minimise: restores the full size. */
    fun unminimisePanel(state: LpLayoutState, id: String): LpLayoutState {
        val current = state.panels[id] ?: return state
        if (!current.minimised) return state
        return state.copy(
            panels = state.panels + (id to current.copy(minimised = false)),
        )
    }

    /** Move a panel to a slot. A slot outside the panel's allowed set
     *  (including reserved TOP/BOTTOM for non-chat panels and BASE for
     *  anything but world_3d) falls back to the panel's default slot —
     *  the model records the correction by using the default, never
     *  silently accepting the request (O1 spec §3.1). world_3d never moves. */
    fun movePanel(
        state: LpLayoutState,
        id: String,
        slot: LpDockSlot,
        stackIndex: Int,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState {
        val panelDef = def(id) ?: return state
        val current = state.panels[id] ?: return state
        if (panelDef.id == "world_3d") return state
        val target = if (slot in panelDef.allowedSlots) slot else panelDef.defaultSlot
        val size = defaultSizeFor(panelDef.copy(defaultSlot = target), state.geometry())
        val rect = if (target == LpDockSlot.FLOATING) {
            current.floatRectDp?.let { floatRect ->
                val effectiveHeightDp = if (current.shaded) {
                    headerHeightDp.coerceAtLeast(1)
                } else {
                    floatRect.heightDp
                }
                clampFloatRect(floatRect, state.viewport, effectiveHeightDp = effectiveHeightDp)
            } ?: centredFloatRect(size.first, size.second, state.viewport)
        } else {
            null
        }
        return state.copy(
            panels = state.panels + (
                id to current.copy(
                    open = true,
                    slot = target,
                    widthDp = size.first,
                    heightDp = size.second,
                    floatRectDp = rect,
                    stackIndex = stackIndex.coerceAtLeast(0),
                    shaded = if (target == LpDockSlot.FLOATING) current.shaded else false,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
    }

    /** Float a panel at a rect (clamped to the viewport, A-O1-13). */
    fun floatPanel(
        state: LpLayoutState,
        id: String,
        rect: LpRect,
        effectiveHeightDp: Int = rect.heightDp,
    ): LpLayoutState {
        val panelDef = def(id) ?: return state
        if (!panelDef.canFloat || panelDef.id == "world_3d") return state
        val clamped = clampFloatRect(rect, state.viewport, effectiveHeightDp = effectiveHeightDp)
        val current = state.panels[id] ?: if (isSecondaryInventoryPanelId(id)) {
            LpPanelState(
                open = false,
                slot = LpDockSlot.HIDDEN,
                widthDp = clamped.widthDp,
                heightDp = clamped.heightDp,
                floatRectDp = null,
                stackIndex = 0,
            )
        } else {
            return state
        }
        return state.copy(
            panels = state.panels + (
                id to current.copy(
                    open = true,
                    slot = LpDockSlot.FLOATING,
                    widthDp = clamped.widthDp,
                    heightDp = clamped.heightDp,
                    floatRectDp = clamped,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
    }

    /** Dock a panel: its floating rect is discarded on docking, never
     *  reused stale (A-O1-4). */
    fun dockPanel(state: LpLayoutState, id: String, slot: LpDockSlot): LpLayoutState {
        val panelDef = def(id) ?: return state
        if (panelDef.id == "world_3d") return state
        val target = if (slot in panelDef.allowedSlots && slot != LpDockSlot.FLOATING) {
            slot
        } else {
            panelDef.defaultSlot
        }
        val size = defaultSizeFor(panelDef.copy(defaultSlot = target), state.geometry())
        val current = state.panels[id] ?: return state
        return state.copy(
            panels = state.panels + (
                id to current.copy(
                    open = true,
                    slot = target,
                    widthDp = size.first,
                    heightDp = size.second,
                    floatRectDp = null,
                    shaded = false,
                    prevSlot = null,
                    prevFloatRectDp = null,
                )
                ),
        )
    }

    /** Pack switch (O1 D-O1-8): open panels stay open, floating rects are
     *  re-clamped, dock sizes re-derive from the new pack. Pack switch
     *  never closes a panel and never resets dock state. This is the
     *  re-geometry primitive; the user-facing switcher is
     *  LpLayoutPackSwitcher.switchPack (O5), which loads the target
     *  pack's stored state and calls this as its repair pass. */
    fun applyPack(
        state: LpLayoutState,
        packKey: String,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState {
        val key = resolvedPackKey(packKey)
        if (key == state.packKey) return state
        val geometry = geometryFor(key)
        val panels = state.panels.mapValues { (id, panelState) ->
            val panelDef = def(id) ?: return@mapValues panelState
            if (panelState.slot == LpDockSlot.FLOATING && panelState.floatRectDp != null) {
                val effectiveHeightDp = if (panelState.shaded) {
                    headerHeightDp.coerceAtLeast(1)
                } else {
                    panelState.floatRectDp.heightDp
                }
                val rect = clampFloatRect(
                    panelState.floatRectDp,
                    state.viewport,
                    effectiveHeightDp = effectiveHeightDp,
                )
                panelState.copy(
                    widthDp = rect.widthDp,
                    heightDp = rect.heightDp,
                    floatRectDp = rect,
                )
            } else if (panelState.slot == LpDockSlot.LEFT || panelState.slot == LpDockSlot.RIGHT) {
                panelState.copy(widthDp = sideDockWidth(geometry))
            } else if (panelState.slot == LpDockSlot.BOTTOM) {
                panelState.copy(heightDp = geometry.chatBarHeightDp)
            } else {
                panelState
            }
        }
        return state.copy(packKey = key, panels = applyNarrowRulePanels(panels, state.viewport, geometry))
    }

    /** Zen toggle (O1 spec §6): flips the flag only — the dock state is
     *  never mutated, so Zen off restores the exact pre-Zen state.
     *  Android's Root.kt zenMode must adopt exactly this: today it also
     *  forces tab changes (zenMode = false when leaving WORLD); the
     *  model-level Zen flag must not be entangled with tab state —
     *  tab changes are UI, Zen is layout state (C122 §7). */
    fun setZen(state: LpLayoutState, on: Boolean): LpLayoutState = if (state.zen == on) state else state.copy(zen = on)

    /** Panels actually visible right now: none in Zen, else every open
     *  panel except world_3d (the base layer), including open transient
     *  secondary inventory floaters. */
    fun visiblePanels(state: LpLayoutState): List<LpPanelDef> {
        if (state.zen) return emptyList()
        val staticVisible = REGISTRY.filter { panelDef ->
            panelDef.id != "world_3d" && (state.panels[panelDef.id]?.open == true)
        }
        val secondaryVisible = state.panels
            .asSequence()
            .filter { (id, panel) -> isSecondaryInventoryPanelId(id) && panel.open }
            .map { it.key }
            .sortedBy { inventoryInstanceNumber(it) ?: Int.MAX_VALUE }
            .mapNotNull { def(it) }
            .toList()
        return if (secondaryVisible.isEmpty()) staticVisible else staticVisible + secondaryVisible
    }

    // ---- Geometry: rects + unobstructed fraction (O1 spec §2) ----

    private fun LpLayoutState.geometry(): LpPackGeometry = geometryFor(packKey)

    /** Dock width for a side slot under the current pack, clamped to
     *  the pack's min/max. */
    fun dockWidth(state: LpLayoutState): Int = state.geometry().dockRailWidthDp.coerceIn(
        state.geometry().sideDockMinWidthDp,
        state.geometry().sideDockMaxWidthDp,
    )

    /** The on-screen rectangle of one visible panel, or null when it
     *  occupies no area (hidden, base layer, or Zen). Stacked side-dock
     *  panels split the available height equally after minimised
     *  panels take their 48-dp strips. */
    fun panelRect(state: LpLayoutState, panelDef: LpPanelDef): LpRect? {
        if (state.zen) return null
        val panelState = state.panels[panelDef.id] ?: return null
        if (!panelState.open) return null
        val geometry = state.geometry()
        val vp = state.viewport
        val topH = geometry.toolbarHeightDp
        val bottomH = geometry.chatBarHeightDp
        return when (panelState.slot) {
            LpDockSlot.BASE, LpDockSlot.HIDDEN -> null

            LpDockSlot.TOP -> LpRect(0, 0, vp.width, geometry.dockBarHeightDp)

            LpDockSlot.BOTTOM -> LpRect(
                0,
                vp.height - bottomH,
                vp.width,
                if (panelState.minimised) HEADER_STRIP_DP else bottomH,
            )

            LpDockSlot.LEFT, LpDockSlot.RIGHT -> {
                val width = dockWidth(state)
                val x = if (panelState.slot == LpDockSlot.LEFT) 0 else vp.width - width
                val siblings = sideStack(state, panelState.slot)
                val availH = (vp.height - topH - bottomH).coerceAtLeast(0)
                val minimisedCount = siblings.count { state.panels[it.id]?.minimised == true }
                val fullCount = (siblings.size - minimisedCount).coerceAtLeast(1)
                val fullH = ((availH - minimisedCount * HEADER_STRIP_DP) / fullCount)
                    .coerceAtLeast(HEADER_STRIP_DP)
                val y = if (panelState.minimised) {
                    topH + siblings.filter { state.panels[it.id]?.minimised == true }
                        .indexOf(panelDef) * HEADER_STRIP_DP
                } else {
                    val fullBefore = siblings.filter { state.panels[it.id]?.minimised == false }
                        .indexOf(panelDef)
                    topH + minimisedCount * HEADER_STRIP_DP + fullBefore * fullH
                }
                val h = if (panelState.minimised) HEADER_STRIP_DP else fullH
                LpRect(x, y, width, h)
            }

            LpDockSlot.FLOATING -> {
                val rect = panelState.floatRectDp
                    ?: centredFloatRect(panelState.widthDp, panelState.heightDp, vp)
                if (panelState.minimised) rect.copy(heightDp = HEADER_STRIP_DP) else rect
            }
        }
    }

    /** Open panels in a side dock, in stack order. */
    private fun sideStack(state: LpLayoutState, slot: LpDockSlot): List<LpPanelDef> = REGISTRY.filter { panelDef ->
        val panelState = state.panels[panelDef.id]
        panelState != null && panelState.open && panelState.slot == slot
    }.sortedBy { state.panels[it.id]?.stackIndex ?: 0 }

    /** Reserved chrome rects (O1 spec §2): the toolbar strip and the
     *  minimap corner always count as covered area. Android bottom-dock
     *  rect is OWED (G-A-O5-1, see the file header) — Root.kt's bottomBar
     *  has no fixed dp height, so no number is invented here. */
    fun chromeRects(state: LpLayoutState): List<LpRect> {
        if (state.zen) return emptyList()
        val geometry = state.geometry()
        val vp = state.viewport
        val minimap = geometry.minimapSizeDp
        return listOf(
            LpRect(0, 0, vp.width, geometry.toolbarHeightDp),
            LpRect(
                (vp.width - minimap).coerceAtLeast(0),
                (vp.height - geometry.chatBarHeightDp - minimap).coerceAtLeast(0),
                minimap,
                minimap,
            ),
        )
    }

    /** Exact union area of axis-aligned rects (x-slab sweep). */
    fun unionArea(rects: List<LpRect>): Long {
        if (rects.isEmpty()) return 0L
        val xs = rects.flatMap { listOf(it.xDp, it.xDp + it.widthDp) }
            .distinct().sorted()
        var area = 0L
        for (i in 0 until xs.size - 1) {
            val x0 = xs[i]
            val x1 = xs[i + 1]
            if (x1 <= x0) continue
            val slabWidth = (x1 - x0).toLong()
            val spans = rects.filter { it.xDp <= x0 && it.xDp + it.widthDp >= x1 }
                .map { it.yDp to it.yDp + it.heightDp }
                .sortedBy { it.first }
            var coveredY = 0L
            var curStart = Int.MIN_VALUE
            var curEnd = Int.MIN_VALUE
            for ((y0, y1) in spans) {
                if (y0 > curEnd) {
                    if (curEnd > Int.MIN_VALUE) coveredY += (curEnd - curStart).toLong()
                    curStart = y0
                    curEnd = y1
                } else if (y1 > curEnd) {
                    curEnd = y1
                }
            }
            if (curEnd > Int.MIN_VALUE) coveredY += (curEnd - curStart).toLong()
            area += slabWidth * coveredY
        }
        return area
    }

    /** Unobstructed fraction (O1 spec §2): 1 minus the union area of all
     *  visible docked + floating panels and reserved chrome, clipped
     *  to the viewport, over the viewport area. 1.0 in Zen (the toggle
     *  itself is excluded as chrome below the measurement threshold,
     *  O1 spec §6) and for a zero-size viewport. */
    fun unobstructedFraction(state: LpLayoutState): Float {
        if (state.zen) return 1.0f
        val vp = state.viewport
        val total = vp.width.toLong() * vp.height.toLong()
        if (total <= 0L) return 1.0f
        val rects = chromeRects(state) +
            visiblePanels(state).mapNotNull { panelRect(state, it) }
        val covered = unionArea(rects).coerceAtMost(total)
        return 1.0f - covered.toFloat() / total.toFloat()
    }

    // ---- Narrow rule (O1 spec §3.2) ----

    /** Narrow-viewport pass: side docks collapse to their minimum and
     *  panels that no longer fit move to FLOATING rather than clipping
     *  (O1 spec §3.2). The trigger is the world floor: when both dock
     *  minima plus MIN_WORLD_WIDTH_DP exceed the viewport width, the
     *  RIGHT dock's panels float (LEFT keeps the people panels). On a
     *  ~390-dp phone this is the default path: Radar floats, Friends
     *  stays LEFT at 240 dp. */
    fun applyNarrowRule(state: LpLayoutState): LpLayoutState {
        if (viewportClass(state.viewport) == LpViewportClass.WIDE) return state
        val geometry = state.geometry()
        val dockW = geometry.sideDockMinWidthDp
        var panels = state.panels.mapValues { (id, panelState) ->
            val panelDef = def(id) ?: return@mapValues panelState
            if ((panelState.slot == LpDockSlot.LEFT || panelState.slot == LpDockSlot.RIGHT) &&
                panelState.open && panelDef.id != "world_3d"
            ) {
                panelState.copy(widthDp = dockW)
            } else {
                panelState
            }
        }
        val needsFloat =
            dockW + dockW + MIN_WORLD_WIDTH_DP > state.viewport.width
        if (needsFloat) {
            var cascade = 0
            panels = panels.mapValues { (id, panelState) ->
                val panelDef = def(id) ?: return@mapValues panelState
                if (panelState.slot == LpDockSlot.RIGHT && panelState.open &&
                    panelDef.id != "world_3d"
                ) {
                    val rect = centredFloatRect(
                        geometry.floatingDefaultWidthDp,
                        geometry.floatingDefaultHeightDp,
                        state.viewport,
                    ).let {
                        it.copy(
                            xDp = (it.xDp + cascade * FLOAT_CASCADE_DP)
                                .coerceAtMost((state.viewport.width - it.widthDp).coerceAtLeast(0)),
                            yDp = (it.yDp + cascade * FLOAT_CASCADE_DP)
                                .coerceAtMost((state.viewport.height - it.heightDp).coerceAtLeast(0)),
                        )
                    }
                    cascade++
                    panelState.copy(
                        slot = LpDockSlot.FLOATING,
                        floatRectDp = rect,
                        widthDp = rect.widthDp,
                        heightDp = rect.heightDp,
                    )
                } else {
                    panelState
                }
            }
        }
        return state.copy(panels = panels)
    }

    private fun applyNarrowRulePanels(
        panels: Map<String, LpPanelState>,
        viewport: LpViewport,
        geometry: LpPackGeometry,
    ): Map<String, LpPanelState> {
        if (viewport.width >= NARROW_BREAKPOINT_DP) return panels
        val dockW = geometry.sideDockMinWidthDp
        var out = panels.mapValues { (id, panelState) ->
            if ((panelState.slot == LpDockSlot.LEFT || panelState.slot == LpDockSlot.RIGHT) &&
                panelState.open && id != "world_3d"
            ) {
                panelState.copy(widthDp = dockW)
            } else {
                panelState
            }
        }
        if (dockW + dockW + MIN_WORLD_WIDTH_DP > viewport.width) {
            var cascade = 0
            out = out.mapValues { (id, panelState) ->
                if (panelState.slot == LpDockSlot.RIGHT && panelState.open && id != "world_3d") {
                    val rect = centredFloatRect(
                        geometry.floatingDefaultWidthDp,
                        geometry.floatingDefaultHeightDp,
                        viewport,
                    ).let {
                        it.copy(
                            xDp = (it.xDp + cascade * FLOAT_CASCADE_DP)
                                .coerceAtMost((viewport.width - it.widthDp).coerceAtLeast(0)),
                            yDp = (it.yDp + cascade * FLOAT_CASCADE_DP)
                                .coerceAtMost((viewport.height - it.heightDp).coerceAtLeast(0)),
                        )
                    }
                    cascade++
                    panelState.copy(
                        slot = LpDockSlot.FLOATING,
                        floatRectDp = rect,
                        widthDp = rect.widthDp,
                        heightDp = rect.heightDp,
                    )
                } else {
                    panelState
                }
            }
        }
        return out
    }

    // ---- Validation (O1 spec §8) ----

    /** Definition errors; empty = valid. Catches duplicate ids, a
     *  default slot outside the panel's allowed set, a panel claiming
     *  BASE other than world_3d, a panel claiming TOP/BOTTOM other than
     *  chat (BOTTOM), and a missing geometry record for a pack key. */
    fun validate(state: LpLayoutState): List<String> {
        val errors = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        for (panelDef in REGISTRY) {
            if (!seen.add(panelDef.id)) errors += "duplicate panel id ${panelDef.id}"
            if (panelDef.defaultSlot !in panelDef.allowedSlots) {
                errors += "panel ${panelDef.id} default slot ${panelDef.defaultSlot} not in allowed slots"
            }
            if (panelDef.defaultSlot == LpDockSlot.BASE && panelDef.id != "world_3d") {
                errors += "panel ${panelDef.id} claims BASE (only world_3d may)"
            }
            if ((
                    panelDef.defaultSlot == LpDockSlot.TOP ||
                        panelDef.defaultSlot == LpDockSlot.BOTTOM
                    ) && panelDef.id != "chat"
            ) {
                errors += "panel ${panelDef.id} claims reserved slot ${panelDef.defaultSlot} (only chat may claim BOTTOM)"
            }
        }
        for (panelDef in REGISTRY) {
            if (panelDef.id == "world_3d") continue
            if (LpDockSlot.BASE in panelDef.allowedSlots) {
                errors += "panel ${panelDef.id} allows BASE"
            }
        }
        if (geometryFor(state.packKey).packKey != resolvedPackKey(state.packKey)) {
            errors += "no geometry for pack ${state.packKey}"
        }
        return errors
    }

    // ---- Persistence (O1 spec §7) ----
    // Keys are namespaced per pack: layout.pack.<key>.panel.<id>.*.
    // O1-implementation extensions of the §7 schema (needed for a true
    // round-trip, A-O1-6): layout.panel.<id>.minimised,
    // layout.panel.<id>.prevSlot, layout.panel.<id>.prevFloatXdp /
    // .prevFloatYdp / .prevFloatWidthDp / .prevFloatHeightDp.
    // Android store: Prefs (SharedPreferences) — the KEY STRINGS below
    // are the contract, the backing store is an implementation choice;
    // LpLayoutPackSwitcher.mergeSave is the merge half of the store
    // write (O5 C-O5-7). Schema version 1.

    fun toProperties(state: LpLayoutState): Map<String, String> {
        val out = mutableMapOf<String, String>()
        out["layout.schemaVersion"] = "1"
        out["layout.packKey"] = state.packKey
        out["layout.paletteKey"] = state.paletteKey
        out["layout.zen"] = state.zen.toString()
        for ((id, panelState) in state.panels) {
            // Transient secondary inventory windows (inventory#2..#4) are never persisted.
            if (isSecondaryInventoryPanelId(id)) continue
            val prefix = "layout.pack.${state.packKey}.panel.$id"
            out["$prefix.open"] = panelState.open.toString()
            out["$prefix.slot"] = panelState.slot.name
            out["$prefix.widthDp"] = panelState.widthDp.toString()
            out["$prefix.heightDp"] = panelState.heightDp.toString()
            out["$prefix.stackIndex"] = panelState.stackIndex.toString()
            out["$prefix.minimised"] = panelState.minimised.toString()
            out["$prefix.shaded"] = panelState.shaded.toString()
            panelState.floatRectDp?.let { rect ->
                out["$prefix.floatXdp"] = rect.xDp.toString()
                out["$prefix.floatYdp"] = rect.yDp.toString()
                out["$prefix.floatWidthDp"] = rect.widthDp.toString()
                out["$prefix.floatHeightDp"] = rect.heightDp.toString()
            }
            panelState.prevSlot?.let { out["$prefix.prevSlot"] = it.name }
            panelState.prevFloatRectDp?.let { rect ->
                out["$prefix.prevFloatXdp"] = rect.xDp.toString()
                out["$prefix.prevFloatYdp"] = rect.yDp.toString()
                out["$prefix.prevFloatWidthDp"] = rect.widthDp.toString()
                out["$prefix.prevFloatHeightDp"] = rect.heightDp.toString()
            }
        }
        return out
    }

    /** Fail-open load (O1 D-O1-9): a missing key takes the panel/pack
     *  default; an unknown panel id is dropped; an unknown slot falls
     *  back to the panel's default slot; an out-of-range size clamps
     *  to the pack's min/max; a corrupt file — or a schemaVersion newer
     *  than the code understands — loads whole-layout defaults.
     *  Loading never throws to the caller. */
    fun fromProperties(
        map: Map<String, String>,
        viewport: LpViewport,
        currentPaletteKey: String = "ink",
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = try {
        fromPropertiesOrDefaults(
            map = map,
            viewport = viewport,
            currentPaletteKey = currentPaletteKey,
            headerHeightDp = headerHeightDp,
        )
    } catch (_: Exception) {
        defaultState(DEFAULT_PACK_KEY, viewport)
    }

    /** O5: load the NAMED pack's namespaced keys from a map that may
     *  hold several packs (the layout store after the O5 merge-save).
     *  Unlike [fromProperties] this never reads `layout.packKey` from
     *  the map — the caller names the pack, so a switch into lcars
     *  loads lcars' stored panels, not whatever pack was saved last
     *  (the pre-O5 loader read the store's top-level packKey and the
     *  pre-O5 save overwrote the store with one pack, so per-pack
     *  memory did not exist — O5 D-O5-3 was unimplementable until this
     *  function + the merged save landed). Unknown key -> polished;
     *  schemaVersion > 1 -> the named pack's defaults; never throws. */
    fun fromPropertiesForPack(
        map: Map<String, String>,
        packKey: String,
        viewport: LpViewport,
        currentPaletteKey: String = "ink",
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState = try {
        fromPropertiesOrDefaults(
            map = map,
            viewport = viewport,
            currentPaletteKey = currentPaletteKey,
            packKeyOverride = packKey,
            headerHeightDp = headerHeightDp,
        )
    } catch (_: Exception) {
        defaultState(resolvedPackKey(packKey), viewport)
    }

    /** Loads the named pack's canonical persisted state without viewport clamping,
     *  viewport dimension capping, or [applyNarrowRule]. Callers should render via
     *  [projectToViewport] while keeping the returned canonical state for persistence. */
    fun fromPropertiesForPackUnclamped(
        map: Map<String, String>,
        packKey: String,
        viewport: LpViewport,
        currentPaletteKey: String = "ink",
    ): LpLayoutState = try {
        fromPropertiesOrDefaults(
            map = map,
            viewport = viewport,
            currentPaletteKey = currentPaletteKey,
            packKeyOverride = packKey,
            clampToViewport = false,
        )
    } catch (_: Exception) {
        defaultStateUnclamped(resolvedPackKey(packKey), viewport)
    }

    private fun fromPropertiesOrDefaults(
        map: Map<String, String>,
        viewport: LpViewport,
        currentPaletteKey: String,
        packKeyOverride: String? = null,
        clampToViewport: Boolean = true,
        headerHeightDp: Int = DEFAULT_SHADED_HEADER_HEIGHT_DP,
    ): LpLayoutState {
        val version = map["layout.schemaVersion"]?.toIntOrNull() ?: 1
        // O5: the forced pack resolves first, so the > 1 fallback is
        // that pack's defaults (not polished's) when a pack is named.
        val packKey = packKeyOverride?.let { resolvedPackKey(it) }
            ?: resolvedPackKey(map["layout.packKey"] ?: DEFAULT_PACK_KEY)
        if (version > 1) {
            return if (clampToViewport) {
                defaultState(packKey, viewport)
            } else {
                defaultStateUnclamped(packKey, viewport)
            }
        }
        val paletteKey = resolvedPaletteKey(map["layout.paletteKey"], currentPaletteKey)
        val zen = map["layout.zen"]?.toBooleanStrictOrNull() ?: false
        val geometry = geometryFor(packKey)
        val panels = REGISTRY.associate { panelDef ->
            val prefix = "layout.pack.$packKey.panel.${panelDef.id}"
            val default = defaultPanelState(panelDef, geometry, viewport)
            if (panelDef.id == "world_3d") {
                return@associate panelDef.id to default
            }
            val open = map["$prefix.open"]?.toBooleanStrictOrNull() ?: default.open
            val slotRaw = map["$prefix.slot"]
            val slot = slotRaw?.let {
                runCatching { LpDockSlot.valueOf(it) }.getOrNull()
            } ?: panelDef.defaultSlot
            val slotOk = if (slot in panelDef.allowedSlots) slot else panelDef.defaultSlot
            val rawWidth = map["$prefix.widthDp"]?.toIntOrNull() ?: default.widthDp
            val rawHeight = map["$prefix.heightDp"]?.toIntOrNull() ?: default.heightDp
            val width = if (clampToViewport) {
                rawWidth.coerceIn(0, viewport.width.coerceAtLeast(1))
            } else {
                rawWidth.coerceAtLeast(0)
            }
            val height = if (clampToViewport) {
                rawHeight.coerceIn(0, viewport.height.coerceAtLeast(1))
            } else {
                rawHeight.coerceAtLeast(0)
            }
            val stackIndex = (map["$prefix.stackIndex"]?.toIntOrNull() ?: 0)
                .coerceAtLeast(0)
            val minimised = map["$prefix.minimised"]?.toBooleanStrictOrNull() ?: false
            val shaded = open &&
                slotOk == LpDockSlot.FLOATING &&
                (map["$prefix.shaded"]?.toBooleanStrictOrNull() ?: false)
            // A closed panel carries no float rect (O1 A-O1-6 canonical
            // closed representation): without the open gate, a closed
            // panel whose def floats would load a centred rect the
            // default state does not have, breaking the persistence
            // round-trip.
            val floatRect = if (open && slotOk == LpDockSlot.FLOATING) {
                val fx = map["$prefix.floatXdp"]?.toIntOrNull()
                val fy = map["$prefix.floatYdp"]?.toIntOrNull()
                val fw = map["$prefix.floatWidthDp"]?.toIntOrNull()
                val fh = map["$prefix.floatHeightDp"]?.toIntOrNull()
                if (fx != null && fy != null && fw != null && fh != null) {
                    if (clampToViewport) {
                        val rect = LpRect(fx, fy, fw, fh)
                        val effectiveHeightDp = if (shaded) headerHeightDp.coerceAtLeast(1) else rect.heightDp
                        clampFloatRect(rect, viewport, effectiveHeightDp = effectiveHeightDp)
                    } else {
                        LpRect(fx, fy, fw.coerceAtLeast(1), fh.coerceAtLeast(1))
                    }
                } else if (clampToViewport) {
                    centredFloatRect(
                        geometry.floatingDefaultWidthDp,
                        geometry.floatingDefaultHeightDp,
                        viewport,
                    )
                } else {
                    null
                }
            } else {
                null
            }
            val prevSlot = map["$prefix.prevSlot"]?.let {
                runCatching { LpDockSlot.valueOf(it) }.getOrNull()
            }
            val prevFloat = run {
                val fx = map["$prefix.prevFloatXdp"]?.toIntOrNull()
                val fy = map["$prefix.prevFloatYdp"]?.toIntOrNull()
                val fw = map["$prefix.prevFloatWidthDp"]?.toIntOrNull()
                val fh = map["$prefix.prevFloatHeightDp"]?.toIntOrNull()
                if (fx != null && fy != null && fw != null && fh != null) {
                    LpRect(fx, fy, fw, fh)
                } else {
                    null
                }
            }
            panelDef.id to LpPanelState(
                open = open, slot = if (open) slotOk else LpDockSlot.HIDDEN,
                widthDp = width, heightDp = height, floatRectDp = floatRect,
                stackIndex = stackIndex, minimised = minimised,
                prevSlot = if (open) null else prevSlot,
                prevFloatRectDp = if (open) null else prevFloat,
                shaded = shaded,
            )
        }
        val state = LpLayoutState(
            packKey = packKey,
            paletteKey = paletteKey,
            zen = zen,
            panels = panels,
            viewport = viewport,
        )
        return if (clampToViewport) applyNarrowRule(state) else state
    }
}
