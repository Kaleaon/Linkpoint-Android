package app.linkpoint.viewer.ui

/**
 * Shared configuration names for overlay form-factor matrix tests registered in
 * `CatalogFormFactorMatrixComposeRobolectricTest`'s known-config guardrail.
 */
object OverlayFormFactorMatrixSpec {
    const val CONFIG_PHONE_320DP = "overlay_matrix_phone_320dp"
    const val CONFIG_FLIP_PHONE_320DP = "overlay_matrix_flip_phone_sc3218_320dp"
    const val CONFIG_FLIP_PHONE_320DP_FONT_SCALE_1_5X = "overlay_matrix_flip_phone_sc3218_320dp_font_scale_1.5x"
    const val CONFIG_FLIP_PHONE_320DP_FONT_SCALE_2_0X = "overlay_matrix_flip_phone_sc3218_320dp_font_scale_2.0x"
    const val CONFIG_FONT_SCALE_1_5X_320DP_IME_OPEN = "overlay_matrix_font_scale_1.5x_320dp_ime_open"
    const val CONFIG_FONT_SCALE_2_0X_320DP_IME_OPEN = "overlay_matrix_font_scale_2.0x_320dp_ime_open"
    const val CONFIG_PHONE_360DP = "overlay_matrix_phone_360dp"
    const val CONFIG_PHONE_360DP_IME_OPEN = "overlay_matrix_phone_360dp_ime_open"
    const val CONFIG_PHONE_412DP = "overlay_matrix_phone_412dp"
    const val CONFIG_LANDSCAPE_640X360DP = "overlay_matrix_landscape_640x360dp"
    const val CONFIG_LANDSCAPE_640X360DP_IME_OPEN = "overlay_matrix_landscape_640x360dp_ime_open"
    const val CONFIG_TABLET_768DP = "overlay_matrix_tablet_768dp"
    const val CONFIG_TABLET_PORTRAIT_840DP = "overlay_matrix_tablet_portrait_840dp"
    const val CONFIG_TABLET_1024DP = "overlay_matrix_tablet_1024dp"
    const val CONFIG_TABLET_1280DP = "overlay_matrix_tablet_1280dp"
    const val CONFIG_RTL_360DP = "overlay_matrix_rtl_360dp"
    const val CONFIG_RTL_TABLET_1024DP = "overlay_matrix_rtl_tablet_1024dp"
    const val CONFIG_FONT_SCALE_1_5X_320DP = "overlay_matrix_font_scale_1.5x_320dp"
    const val CONFIG_FONT_SCALE_2_0X_320DP = "overlay_matrix_font_scale_2.0x_320dp"
    const val CONFIG_FONT_SCALE_1_5X_360DP = "overlay_matrix_font_scale_1.5x_360dp"
    const val CONFIG_FONT_SCALE_2_0X_360DP = "overlay_matrix_font_scale_2.0x_360dp"
    const val CONFIG_FONT_SCALE_1_5X_TABLET_1024DP = "overlay_matrix_font_scale_1.5x_tablet_1024dp"
    const val CONFIG_FONT_SCALE_2_0X_TABLET_1024DP = "overlay_matrix_font_scale_2.0x_tablet_1024dp"
    const val CONFIG_FOLDABLE_BOOK_600DP = "overlay_matrix_foldable_book_600dp"
    const val CONFIG_FOLDABLE_BOOK_600DP_RTL = "overlay_matrix_foldable_book_600dp_rtl"
    const val CONFIG_FOLDABLE_TABLETOP_600DP = "overlay_matrix_foldable_tabletop_600dp"
    const val CONFIG_FOLDABLE_TABLETOP_600DP_RTL = "overlay_matrix_foldable_tabletop_600dp_rtl"
    const val CONFIG_FOLDABLE_BOOK_840DP = "overlay_matrix_foldable_book_840dp"
    const val CONFIG_FOLDABLE_BOOK_840DP_IME_OPEN = "overlay_matrix_foldable_book_840dp_ime_open"
    const val CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_1_5X = "overlay_matrix_foldable_book_840dp_font_scale_1.5x"
    const val CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_2_0X = "overlay_matrix_foldable_book_840dp_font_scale_2.0x"
    const val CONFIG_FOLDABLE_TABLETOP_840DP = "overlay_matrix_foldable_tabletop_840dp"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_IME_OPEN = "overlay_matrix_foldable_tabletop_840dp_ime_open"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_1_5X = "overlay_matrix_foldable_tabletop_840dp_font_scale_1.5x"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_2_0X = "overlay_matrix_foldable_tabletop_840dp_font_scale_2.0x"
    const val CONFIG_PHONE_360DP_PACK_LCARS = "overlay_matrix_phone_360dp_pack_lcars"
    const val CONFIG_PHONE_360DP_PACK_WIN95 = "overlay_matrix_phone_360dp_pack_win95"
    const val CONFIG_PHONE_360DP_PACK_PIP_BOY = "overlay_matrix_phone_360dp_pack_pip_boy"
    const val CONFIG_PHONE_360DP_PACK_TERMINAL = "overlay_matrix_phone_360dp_pack_terminal"
    const val CONFIG_PHONE_360DP_PACK_ORBITAL = "overlay_matrix_phone_360dp_pack_orbital"
    const val CONFIG_PHONE_360DP_PACK_LIQUID_GLASS = "overlay_matrix_phone_360dp_pack_liquid_glass"
    const val CONFIG_TABLET_1024DP_PACK_LCARS = "overlay_matrix_tablet_1024dp_pack_lcars"
    const val CONFIG_TABLET_1024DP_PACK_WIN95 = "overlay_matrix_tablet_1024dp_pack_win95"
    const val CONFIG_TABLET_1024DP_PACK_PIP_BOY = "overlay_matrix_tablet_1024dp_pack_pip_boy"
    const val CONFIG_TABLET_1024DP_PACK_TERMINAL = "overlay_matrix_tablet_1024dp_pack_terminal"
    const val CONFIG_TABLET_1024DP_PACK_ORBITAL = "overlay_matrix_tablet_1024dp_pack_orbital"
    const val CONFIG_TABLET_1024DP_PACK_LIQUID_GLASS = "overlay_matrix_tablet_1024dp_pack_liquid_glass"

    val INVARIANT_CONFIG_NAMES: Set<String> = linkedSetOf(
        CONFIG_PHONE_320DP,
        CONFIG_FLIP_PHONE_320DP,
        CONFIG_FLIP_PHONE_320DP_FONT_SCALE_1_5X,
        CONFIG_FLIP_PHONE_320DP_FONT_SCALE_2_0X,
        CONFIG_FONT_SCALE_1_5X_320DP_IME_OPEN,
        CONFIG_FONT_SCALE_2_0X_320DP_IME_OPEN,
        CONFIG_PHONE_360DP,
        CONFIG_PHONE_360DP_IME_OPEN,
        CONFIG_PHONE_412DP,
        CONFIG_LANDSCAPE_640X360DP,
        CONFIG_LANDSCAPE_640X360DP_IME_OPEN,
        CONFIG_TABLET_768DP,
        CONFIG_TABLET_PORTRAIT_840DP,
        CONFIG_TABLET_1024DP,
        CONFIG_TABLET_1280DP,
        CONFIG_RTL_360DP,
        CONFIG_RTL_TABLET_1024DP,
        CONFIG_FONT_SCALE_1_5X_320DP,
        CONFIG_FONT_SCALE_2_0X_320DP,
        CONFIG_FONT_SCALE_1_5X_360DP,
        CONFIG_FONT_SCALE_2_0X_360DP,
        CONFIG_FONT_SCALE_1_5X_TABLET_1024DP,
        CONFIG_FONT_SCALE_2_0X_TABLET_1024DP,
        CONFIG_FOLDABLE_BOOK_600DP,
        CONFIG_FOLDABLE_BOOK_600DP_RTL,
        CONFIG_FOLDABLE_TABLETOP_600DP,
        CONFIG_FOLDABLE_TABLETOP_600DP_RTL,
        CONFIG_FOLDABLE_BOOK_840DP,
        CONFIG_FOLDABLE_BOOK_840DP_IME_OPEN,
        CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_1_5X,
        CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_2_0X,
        CONFIG_FOLDABLE_TABLETOP_840DP,
        CONFIG_FOLDABLE_TABLETOP_840DP_IME_OPEN,
        CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_1_5X,
        CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_2_0X,
        CONFIG_PHONE_360DP_PACK_LCARS,
        CONFIG_PHONE_360DP_PACK_WIN95,
        CONFIG_PHONE_360DP_PACK_PIP_BOY,
        CONFIG_PHONE_360DP_PACK_TERMINAL,
        CONFIG_PHONE_360DP_PACK_ORBITAL,
        CONFIG_PHONE_360DP_PACK_LIQUID_GLASS,
        CONFIG_TABLET_1024DP_PACK_LCARS,
        CONFIG_TABLET_1024DP_PACK_WIN95,
        CONFIG_TABLET_1024DP_PACK_PIP_BOY,
        CONFIG_TABLET_1024DP_PACK_TERMINAL,
        CONFIG_TABLET_1024DP_PACK_ORBITAL,
        CONFIG_TABLET_1024DP_PACK_LIQUID_GLASS,
    )
}
