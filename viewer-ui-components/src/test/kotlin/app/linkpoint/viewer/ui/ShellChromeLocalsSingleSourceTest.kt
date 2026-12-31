package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class ShellChromeLocalsSingleSourceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shellChromePrimitivesDeclaresNoDuplicateShellLocalsAndResolvesCanonicalKeys() {
        val primitivesClass = Class.forName("app.linkpoint.viewer.ui.ShellChromePrimitivesKt")
        val localsClass = Class.forName("app.linkpoint.viewer.ui.ShellChromeLocalsKt")

        val primitiveMethodNames = primitivesClass.declaredMethods.mapTo(HashSet()) { it.name }

        val canonicalLocals: List<Pair<String, Any>> = listOf(
            "getLocalCompactNavBarScrollable" to LocalCompactNavBarScrollable,
            "getLocalCompactNavBarAvailableWidth" to LocalCompactNavBarAvailableWidth,
            "getLocalShellOverlayInsets" to LocalShellOverlayInsets,
            "getLocalShellTopLeadingClearance" to LocalShellTopLeadingClearance,
            "getLocalShellTopLeadingClearanceReporter" to LocalShellTopLeadingClearanceReporter,
            "getLocalShellBottomChromeHeightDp" to LocalShellBottomChromeHeightDp,
            "getLocalShellLeadingPaneBottomDock" to LocalShellLeadingPaneBottomDock,
            "getLocalShellTopOverlayInsetReporter" to LocalShellTopOverlayInsetReporter,
            "getLocalShellCompactHeightPolicy" to LocalShellCompactHeightPolicy,
            "getLocalRenderedNavChromeMode" to LocalRenderedNavChromeMode,
            "getLocalInSplitCockpitPane" to LocalInSplitCockpitPane,
        )

        for ((getterName, resolvedLocal) in canonicalLocals) {
            assertFalse(
                "ShellChromePrimitivesKt must not declare duplicate getter $getterName",
                getterName in primitiveMethodNames,
            )
            val canonicalInstance = localsClass.getDeclaredMethod(getterName).invoke(null)
            assertSame(
                "Unqualified :app reference for $getterName must resolve to ShellChromeLocalsKt instance",
                canonicalInstance,
                resolvedLocal,
            )
        }
    }
}
