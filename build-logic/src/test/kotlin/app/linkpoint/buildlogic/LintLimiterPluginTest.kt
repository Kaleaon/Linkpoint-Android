package app.linkpoint.buildlogic

import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LintLimiterPluginTest {
    @Test
    fun isLintTaskNameMatchesStandardAndVitalAnalysisAndReportTasks() {
        val expectedMatches = listOf(
            "lintAnalyze",
            "lintAnalyzeDebug",
            "lintAnalyzeRelease",
            "lintReport",
            "lintReportDebug",
            "lintReportRelease",
            "lintVitalAnalyze",
            "lintVitalAnalyzeRelease",
            "lintVitalReport",
            "lintVitalReportRelease",
        )
        for (taskName in expectedMatches) {
            assertTrue(
                "Expected LintLimiterPlugin.isLintTaskName to match $taskName",
                LintLimiterPlugin.isLintTaskName(taskName),
            )
        }
    }

    @Test
    fun isLintTaskNameExcludesNonAnalysisAndLifecycleTasks() {
        val expectedNonMatches = listOf(
            "lint",
            "lintDebug",
            "lintRelease",
            "lintVitalRelease",
            "lintFixDebug",
            "generateLintVitalReportModel",
            "compileDebugKotlin",
            "testDebugUnitTest",
            "assembleRelease",
        )
        for (taskName in expectedNonMatches) {
            assertFalse(
                "Expected LintLimiterPlugin.isLintTaskName not to match $taskName",
                LintLimiterPlugin.isLintTaskName(taskName),
            )
        }
    }

    @Test
    fun pluginAppliesCleanlyToProject() {
        val project = ProjectBuilder.builder().withName("lint-limiter-test").build()
        project.plugins.apply(LintLimiterPlugin::class.java)
        assertTrue(project.plugins.hasPlugin(LintLimiterPlugin::class.java))
    }
}
