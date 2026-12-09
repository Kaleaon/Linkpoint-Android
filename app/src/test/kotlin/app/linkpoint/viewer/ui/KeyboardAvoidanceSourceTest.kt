package app.linkpoint.viewer.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun allRootShellsAndZenModeApplyImeSafeInsets() {
        val root = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt")

        // Helper must consume Scaffold padding before applying imePadding so bottom insets never double-count.
        assertTrue(root.contains("fun Modifier.keyboardSafeScaffoldBody("))
        assertTrue(root.contains(".consumeWindowInsets(scaffoldPadding)"))
        assertTrue(root.contains(".imePadding()"))

        // 7 Scaffold-backed bodies (Zen Mode + 6 shells: Polished, Terminal, Metro, Rule&Rail, Press, Orbital, Compact -> 8 usages)
        // plus LCARS using WindowInsets.navigationBars.union(WindowInsets.ime).
        val helperUsages = Regex("""keyboardSafeScaffoldBody\s*\(\s*pad\s*\)""").findAll(root).count()
        assertTrue(
            "Expected all 7 Scaffold shells + Zen Mode (8 total) to use keyboardSafeScaffoldBody(pad), found $helperUsages",
            helperUsages >= 8,
        )
        assertTrue(
            "LCARS shell must union navigationBars and ime insets",
            root.contains("WindowInsets.navigationBars.union(WindowInsets.ime)"),
        )

        // All 5 mobile bottom-bar shells in Root must hide their bottom dock while the IME is visible.
        val bottomBarGuards = Regex("""if\s*\(\s*!isWide\s*&&\s*!imeVisible\s*\)""").findAll(root).count()
        assertTrue(
            "Expected all 5 mobile bottom-bar shells in Root to hide bottomBar when IME is visible, found $bottomBarGuards",
            bottomBarGuards >= 5,
        )

        // All 4 new linkpoint-design shells in DesignPackShells must also apply keyboardSafeScaffoldBody(pad) and hide bottom bars when IME is visible.
        val designShells = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/DesignPackShells.kt")
        val designHelperUsages = Regex("""keyboardSafeScaffoldBody\s*\(\s*pad\s*\)""").findAll(designShells).count()
        assertTrue(
            "Expected all 4 DesignPackShells to use keyboardSafeScaffoldBody(pad), found $designHelperUsages",
            designHelperUsages >= 4,
        )
        val designBottomBarGuards = Regex("""if\s*\(\s*!isWide\s*&&\s*!imeVisible\s*\)""").findAll(designShells).count()
        assertTrue(
            "Expected all 4 DesignPackShells to hide bottomBar when IME is visible, found $designBottomBarGuards",
            designBottomBarGuards >= 4,
        )

        // All 5 classic app shells in ClassicAppShells must also apply keyboardSafeScaffoldBody(pad) and hide bottom bars when IME is visible.
        val classicShells = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ClassicAppShells.kt")
        val classicHelperUsages = Regex("""keyboardSafeScaffoldBody\s*\(\s*pad\s*\)""").findAll(classicShells).count()
        assertTrue(
            "Expected all 5 ClassicAppShells to use keyboardSafeScaffoldBody(pad), found $classicHelperUsages",
            classicHelperUsages >= 5,
        )
        val classicBottomBarGuards = Regex("""if\s*\(\s*!isWide\s*&&\s*!imeVisible\s*\)""").findAll(classicShells).count()
        assertTrue(
            "Expected all 5 ClassicAppShells to hide bottomBar when IME is visible, found $classicBottomBarGuards",
            classicBottomBarGuards >= 5,
        )
    }

    @Test
    fun chatScreenAnchorsComposerAtBottomWithImeSendAndAutoScroll() {
        val chat = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt")

        assertTrue("Composer must support keyboard Send action", chat.contains("ImeAction.Send"))
        assertTrue("Composer must expose chat_composer_input testTag", chat.contains("testTag(\"chat_composer_input\")"))
        assertTrue("Transcripts must observe WindowInsets.ime to scroll latest messages into view", chat.contains("WindowInsets.ime"))

        // In LocalChat, Shout toggle is embedded inline inside Composer so the typing field sits flush above the keyboard.
        val localChatBlock = chat.substringAfter("private fun LocalChat(").substringBefore("private fun Messages(")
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
            assertTrue("$relPath must apply .imePadding()", src.contains(".imePadding()"))
        }

        // Manifest keeps adjustResize enabled for pre-API-35 / compatibility fallback.
        val manifest = readAppSource("src/main/AndroidManifest.xml")
        assertTrue(manifest.contains("android:windowSoftInputMode=\"adjustResize\""))
        assertFalse(manifest.contains("adjustNothing"))
    }
}
