package app.linkpoint.viewer.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val POLISHED_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.GLASS,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 16.dp,
        controlRadius = 10.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 12.dp,
            blurRadius = 28.dp,
            color = Color(0x2E000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 32.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.02f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 16.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 10.dp,
            blurRadius = 24.dp,
            color = Color(0x2E000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 12.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 12.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 16.dp,
        buttonRadius = 10.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 20.dp,
            color = Color(0x26000000),
        ),
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
)

internal val ORBITAL_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.GLASS,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 26.dp,
        controlRadius = 999.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 12.dp,
            blurRadius = 28.dp,
            color = Color(0x2E000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 32.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.06f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 20.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 10.dp,
            blurRadius = 24.dp,
            color = Color(0x2E000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 999.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 999.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 20.dp,
        buttonRadius = 999.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 20.dp,
            color = Color(0x26000000),
        ),
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
)

internal val COMPACT_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 24.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 10.dp,
        controlRadius = 6.dp,
        borderWidth = 1.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 26.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.02f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 10.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 6.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 6.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 10.dp,
        buttonRadius = 6.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(
        titleCapRadius = 10.dp,
        showElbowBar = false,
    ),
)

internal val STARGATE_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.STARGATE_TACTICAL,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 6.dp,
        controlRadius = 4.dp,
        borderWidth = 1.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.08f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 6.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 4.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 4.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 6.dp,
        buttonRadius = 4.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 30.dp,
        titleCapRadius = 4.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val WINAMP_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 2.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 3.dp,
            offsetY = 3.dp,
            blurRadius = 0.dp,
            color = Color(0x73000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.06f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 2.dp,
            offsetY = 2.dp,
            blurRadius = 0.dp,
            color = Color(0x66000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 2.dp,
            offsetY = 2.dp,
            blurRadius = 0.dp,
            color = Color(0x66000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 30.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val PSP_XMB_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 12.dp,
        controlRadius = 8.dp,
        borderWidth = 0.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.04f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 12.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 8.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 8.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 12.dp,
        buttonRadius = 8.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(
        titleCapRadius = 12.dp,
        showElbowBar = false,
    ),
)

internal val MAC_AQUA_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 12.dp,
        controlRadius = 8.dp,
        borderWidth = 1.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.01f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 12.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 10.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 10.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 12.dp,
        buttonRadius = 8.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(
        titleCapRadius = 12.dp,
        showElbowBar = false,
    ),
)

internal val TERMINAL_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.TERMINAL_BAR,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 4.dp,
        controlRadius = 4.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec.NONE,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.1f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 4.dp,
        dropdownShadow = DesktopShadowSpec.NONE,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 4.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 4.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 4.dp,
        buttonRadius = 4.dp,
        shadow = DesktopShadowSpec.NONE,
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 28.dp,
        titleCapRadius = 4.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val PIP_BOY_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.TERMINAL_BAR,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 2.dp,
        controlRadius = 2.dp,
        borderWidth = 1.5.dp,
        shadow = DesktopShadowSpec.NONE,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.1f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 2.dp,
        dropdownShadow = DesktopShadowSpec.NONE,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 2.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 2.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 2.dp,
        buttonRadius = 2.dp,
        shadow = DesktopShadowSpec.NONE,
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 28.dp,
        titleCapRadius = 2.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val SWISS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.RULE,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.02f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 26.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val BRUTALIST_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.FLAT,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.0f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 26.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val SKEUOMORPH_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 12.dp,
        controlRadius = 10.dp,
        borderWidth = 1.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.01f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 12.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 8.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 8.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 10.dp,
        buttonRadius = 8.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(
        titleCapRadius = 12.dp,
        showElbowBar = false,
    ),
)

internal val LCARS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.LCARS_ELBOW,
        cornerStyle = DesktopCornerStyle.PILL,
        panelRadius = 22.dp,
        controlRadius = 999.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.12f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 12.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 999.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 999.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 16.dp,
        buttonRadius = 999.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 36.dp,
        titleCapRadius = 999.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = true,
    ),
)

internal val METRO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.FLAT,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.02f,
        textTransform = DesktopTextTransform.LOWERCASE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = false,
            offsetX = 0.dp,
            offsetY = 0.dp,
            blurRadius = 0.dp,
            color = Color(0x00000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 26.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val FRUTIGER_AERO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.GLASS,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 16.dp,
        controlRadius = 12.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 12.dp,
            blurRadius = 32.dp,
            color = Color(0x38000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.06f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 12.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 10.dp,
            blurRadius = 28.dp,
            color = Color(0x40000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 12.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 12.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 16.dp,
        buttonRadius = 10.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 20.dp,
            color = Color(0x33000000),
        ),
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
)

internal val ART_DECO_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.GEOMETRIC_STEPPED,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 16.dp,
            blurRadius = 40.dp,
            color = Color(0xBF000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.18f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 14.dp,
            blurRadius = 30.dp,
            color = Color(0xB3000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 24.dp,
            color = Color(0x99000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 30.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val PRESS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.EDITORIAL,
        cornerStyle = DesktopCornerStyle.QUIET,
        panelRadius = 3.dp,
        controlRadius = 2.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 6.dp,
            blurRadius = 16.dp,
            color = Color(0x26000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.08f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 3.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 20.dp,
            color = Color(0x26000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 2.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 2.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 3.dp,
        buttonRadius = 2.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 4.dp,
            blurRadius = 12.dp,
            color = Color(0x1F000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 26.dp,
        titleCapRadius = 3.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val LIQUID_GLASS_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 28.dp,
        headerStyle = DesktopHeaderStyle.GLASS,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 22.dp,
        controlRadius = 999.dp,
        borderWidth = 1.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 12.dp,
            blurRadius = 28.dp,
            color = Color(0x2E000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 32.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.04f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 18.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 10.dp,
            blurRadius = 24.dp,
            color = Color(0x2E000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 999.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 999.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 22.dp,
        buttonRadius = 999.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 0.dp,
            offsetY = 8.dp,
            blurRadius = 20.dp,
            color = Color(0x26000000),
        ),
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
)

internal val M3_EXPRESSIVE_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = DesktopAdaptation.DEFAULT.windowChrome.titleBarHeight,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.ROUNDED,
        panelRadius = 24.dp,
        controlRadius = 12.dp,
        borderWidth = 0.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = DesktopAdaptation.DEFAULT.menuBar.height,
        fontSize = DesktopAdaptation.DEFAULT.menuBar.fontSize,
        letterSpacingEm = 0.0f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 16.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = DesktopAdaptation.DEFAULT.taskbar.height,
        buttonRadius = 16.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 16.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 20.dp,
        buttonRadius = 12.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopAdaptation.DEFAULT.sweep.copy(showElbowBar = false),
)

internal val CYBERPUNK_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 26.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 6.dp,
        controlRadius = 4.dp,
        borderWidth = 1.dp,
        shadow = DesktopAdaptation.DEFAULT.windowChrome.shadow,
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.08f,
        textTransform = DesktopTextTransform.UPPERCASE,
        dropdownRadius = 6.dp,
        dropdownShadow = DesktopAdaptation.DEFAULT.menuBar.dropdownShadow,
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 4.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 4.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 6.dp,
        buttonRadius = 4.dp,
        shadow = DesktopAdaptation.DEFAULT.cameraHud.shadow,
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 30.dp,
        titleCapRadius = 4.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)

internal val WIN95_DESKTOP_ADAPTATION: DesktopAdaptation = DesktopAdaptation(
    windowChrome = DesktopWindowChromeTokens(
        titleBarHeight = 32.dp,
        headerStyle = DesktopHeaderStyle.STANDARD,
        cornerStyle = DesktopCornerStyle.SHARP,
        panelRadius = 0.dp,
        controlRadius = 0.dp,
        borderWidth = 2.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 2.dp,
            offsetY = 2.dp,
            blurRadius = 0.dp,
            color = Color(0x73000000),
        ),
    ),
    menuBar = DesktopMenuBarTokens(
        height = 28.dp,
        fontSize = 11.sp,
        letterSpacingEm = 0.02f,
        textTransform = DesktopTextTransform.NONE,
        dropdownRadius = 0.dp,
        dropdownShadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 2.dp,
            offsetY = 2.dp,
            blurRadius = 0.dp,
            color = Color(0x73000000),
        ),
    ),
    taskbar = DesktopTaskbarTokens(
        height = 40.dp,
        buttonRadius = 0.dp,
        dockAlignment = DesktopDockAlignment.LEFT,
        quickChatBorderRadius = 0.dp,
    ),
    cameraHud = DesktopAdaptationCameraHudTokens(
        panelRadius = 0.dp,
        buttonRadius = 0.dp,
        shadow = DesktopShadowSpec(
            enabled = true,
            offsetX = 2.dp,
            offsetY = 2.dp,
            blurRadius = 0.dp,
            color = Color(0x73000000),
        ),
    ),
    sweep = DesktopSweepTokens(
        elbowWidth = 28.dp,
        titleCapRadius = 0.dp,
        accentBand = DesktopAccentBand.PRIMARY,
        showElbowBar = false,
    ),
)
