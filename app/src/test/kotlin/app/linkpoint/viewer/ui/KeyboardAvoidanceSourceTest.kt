package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guardrail tests ensuring every navigation shell, Zen Mode, chat composer, and custom modal
 * dialog with text inputs applies edge-to-edge IME avoidance so chat and text boxes always stay
 * visibly above the on-screen soft keyboard.
 */
class KeyboardAvoidanceSourceTest {

    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    private fun readUiSymbol(symbolName: String): String = KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", symbolName)

    @Test
    fun allRootShellsAndZenModeApplyImeSafeInsets() {
        val root = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/Root.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootActiveContentHost.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootMainShellHost.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootDestinationRouting.kt",
        ).joinToString("\n", transform = ::readAppSource)

        // Helper must consume Scaffold padding before applying imePadding so bottom insets never double-count.
        assertTrue(root.contains("fun Modifier.keyboardSafeScaffoldBody("))
        assertTrue(root.contains(".consumeWindowInsets(scaffoldPadding)"))
        assertTrue(root.contains(".imePadding()"))

        // ShellScaffoldFrame must apply keyboardSafeScaffoldBody(pad) and hide bottomBar while IME is visible.
        val scaffoldFrameBlock = root
            .substringAfter("internal fun ShellScaffoldFrame(")
            .substringBefore("internal fun ShellHeaderRow(")
        assertTrue(
            "ShellScaffoldFrame must apply keyboardSafeScaffoldBody(pad)",
            scaffoldFrameBlock.contains("Modifier.keyboardSafeScaffoldBody(pad)"),
        )
        assertTrue(
            "ShellScaffoldFrame must hide bottomBar while IME is visible",
            scaffoldFrameBlock.contains("!imeVisible"),
        )

        // Zen Mode applies keyboardSafeScaffoldBody(pad) directly, 7 Root shells delegate to ShellScaffoldFrame,
        // and LCARS keeps safeAreaChromeInsets() on its outer frame while applying imePadding() to its content body.
        assertTrue(
            "Zen Mode must apply keyboardSafeScaffoldBody(pad)",
            Regex("""keyboardSafeScaffoldBody\s*\(\s*pad\s*\)""").findAll(root).count() >= 2,
        )
        val rootShellsSrc = listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/RootNavChromeShells.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/TerminalWireframeShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/MetroPivotShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RuleAndRailShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/PressEditorialShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/CompactDockShell.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/RootOrbitalShell.kt",
        ).joinToString("\n", transform = ::readAppSource)
        val rootFrameUsages = Regex("""ShellScaffoldFrame\s*\(""").findAll(rootShellsSrc).count()
        assertTrue(
            "Expected all 7 Scaffold-backed Root shells to use ShellScaffoldFrame, found $rootFrameUsages",
            rootFrameUsages >= 7,
        )
        val lcarsShellSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/RootLcarsShell.kt")
        assertTrue(
            "LCARS shell must use safeAreaChromeInsets() on its outer frame and .imePadding() on its content body",
            Regex(
                """internal fun LcarsSplitFrameShell\([\s\S]*?val lcarsInsets = safeAreaChromeInsets\(\)[\s\S]*?\.imePadding\(\)""",
            ).containsMatchIn(lcarsShellSrc),
        )

        // The 3 Scaffold-backed shells in DesignPackShells delegate to ShellScaffoldFrame,
        // while LiquidGlassShell uses a full-bleed overlay Box with .imePadding() and !imeVisible dock hiding
        // (verified behaviorally in LiquidGlassShellOverlayComposeRobolectricTest).
        val designShells = listOf("PipBoyConsoleShell", "StargateCommandShell", "M3ExpressiveShell")
            .joinToString("\n", transform = ::readUiSymbol)
        val designFrameUsages = Regex("""ShellScaffoldFrame\s*\(""").findAll(designShells).count()
        assertTrue(
            "Expected all 3 Scaffold-backed DesignPackShells to use ShellScaffoldFrame, found $designFrameUsages",
            designFrameUsages >= 3,
        )

        // All 5 classic app shells must delegate to ShellScaffoldFrame.
        val classicShells = listOf(
            "WinampClassicShell",
            "Win95ClassicShell",
            "FrutigerAeroShell",
            "PspXmbShell",
            "MacAquaShell",
        ).joinToString("\n", transform = ::readUiSymbol)
        val classicFrameUsages = Regex("""ShellScaffoldFrame\s*\(""").findAll(classicShells).count()
        assertTrue(
            "Expected all 5 ClassicAppShells to use ShellScaffoldFrame, found $classicFrameUsages",
            classicFrameUsages >= 5,
        )
    }

    @Test
    fun chatScreenAnchorsComposerAtBottomWithImeSendAndAutoScroll() {
        val chat = KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")

        assertTrue("Composer must support keyboard Send action", chat.contains("ImeAction.Send"))
        assertTrue("Composer must expose chat_composer_input testTag", chat.contains("testTag(\"chat_composer_input\")"))
        assertTrue("Transcripts must observe WindowInsets.ime to scroll latest messages into view", chat.contains("WindowInsets.ime"))

        // In LocalChat, Shout toggle is embedded inline inside Composer so the typing field sits flush above the keyboard.
        val localChatBlock = readUiSymbol("LocalChat")
        val composerIdx = localChatBlock.indexOf("Composer(")
        val shoutIdx = localChatBlock.indexOf("chat_shout_switch")
        assertTrue("Expected inline chat_shout_switch inside LocalChat Composer", composerIdx >= 0 && shoutIdx > composerIdx)
        assertFalse("LocalChat should no longer render a separate ThemedSwitchRow above Composer", localChatBlock.contains("ThemedSwitchRow"))
    }

    @Test
    fun customModalDialogsWithTextInputsApplyImePadding() {
        for (relPath in listOf(
            "src/main/kotlin/app/linkpoint/viewer/ui/LslScriptEditorDialog.kt",
            "src/main/kotlin/app/linkpoint/viewer/ui/LindenPaymentModal.kt",
        )) {
            val src = readAppSource(relPath)
            assertTrue("$relPath must set decorFitsSystemWindows = false for edge-to-edge IME handling", src.contains("decorFitsSystemWindows = false"))
            assertTrue("$relPath must use ThemedDialog (which applies .imePadding() and systemBarsPadding())", src.contains("ThemedDialog("))
        }

        // Manifest keeps adjustResize enabled for pre-API-35 / compatibility fallback.
        val manifest = readAppSource("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:windowSoftInputMode=\"adjustResize\""))
        assertFalse(manifest.contains("adjustNothing"))
    }

    @Test
    fun loginStartupOverlayPairsSafeAreaChromePaddingWithImePadding() {
        val src = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/LoginStartupOverlay.kt")
        assertTrue(
            "LoginStartupOverlay must keep .background(cs.background) before .safeAreaChromePadding().imePadding() on its root container",
            Regex(
                """\.background\(cs\.background\)\s*\.safeAreaChromePadding\(\)\s*\.imePadding\(\)""",
            ).containsMatchIn(src),
        )
    }
}
