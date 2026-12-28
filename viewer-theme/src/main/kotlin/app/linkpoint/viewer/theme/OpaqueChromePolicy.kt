package app.linkpoint.viewer.theme

/**
 * Returns `true` when [this] chrome profile mandates flat, fully opaque surfaces and foregrounds
 * (currently [ChromeProfile.BRUTALIST]).
 */
fun ChromeProfile.requiresOpaqueChrome(): Boolean = this == ChromeProfile.BRUTALIST

/**
 * Returns `true` when [this] navigation chrome mandates flat, fully opaque surfaces and
 * foregrounds (currently [NavChrome.BRUTALIST]).
 */
fun NavChrome.requiresOpaqueChrome(): Boolean = this == NavChrome.BRUTALIST

/**
 * Returns `true` when [this] layout pack's resolved [ChromeProfile] requires fully opaque surfaces
 * and foreground alphas.
 */
fun LayoutPack.requiresOpaqueChrome(): Boolean = resolveChromeProfile(this).requiresOpaqueChrome()

/**
 * Returns `true` when [this] resolved look requires fully opaque surfaces and foreground alphas.
 */
fun ResolvedLook.requiresOpaqueChrome(): Boolean = chromeProfile.requiresOpaqueChrome()
