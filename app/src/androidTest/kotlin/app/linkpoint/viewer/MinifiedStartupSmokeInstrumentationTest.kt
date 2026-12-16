package app.linkpoint.viewer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import com.google.mlkit.common.sdkinternal.MlKitContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start smoke suite designed to run against the R8-minified `minifiedSmoke`
 * build type on the `pixel6Api34Atd` Gradle Managed Device.
 *
 * Verifies that pre-splash content providers (`InitializationProvider`,
 * `MlKitInitProvider`), Room/WorkManager initialization, `LinkpointApp.onCreate()`,
 * and `MainActivity` launch cleanly under R8 full mode without reflective
 * `NoSuchMethodException` / `ClassNotFoundException` / `MissingDependencyException`
 * startup crashes.
 */
@RunWith(AndroidJUnit4::class)
class MinifiedStartupSmokeInstrumentationTest {

    @get:Rule
    val grantNotificationPermissionRule: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            GrantPermissionRule.grant()
        }

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun startupProvidersAndApplicationInitializeCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        assertNotNull("Expected LinkpointApp.bugReporter to be initialized", app.bugReporter)
        assertNotNull("Expected LinkpointApp.host to be initialized", app.host)

        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PROVIDERS,
        )
        val providersByName = packageInfo.providers?.associateBy { it.name }.orEmpty()
        val initProvider = providersByName["androidx.startup.InitializationProvider"]
        assertNotNull(
            "Expected androidx.startup.InitializationProvider in merged manifest",
            initProvider,
        )
        assertTrue(
            "Expected androidx.startup.InitializationProvider to be enabled",
            initProvider!!.enabled,
        )
        val mlKitProvider = providersByName["com.google.mlkit.common.internal.MlKitInitProvider"]
        assertNotNull(
            "Expected com.google.mlkit.common.internal.MlKitInitProvider in merged manifest",
            mlKitProvider,
        )
        assertTrue(
            "Expected com.google.mlkit.common.internal.MlKitInitProvider to be enabled",
            mlKitProvider!!.enabled,
        )

        // Verify reflective startup classes kept by app/proguard-rules.pro retain
        // their no-arg constructors under R8 full mode (#577 and 2.0.484 regressions).
        for (className in listOf(
            "androidx.work.WorkManagerInitializer",
            "androidx.work.impl.WorkDatabase_Impl",
            "com.google.mlkit.common.internal.CommonComponentRegistrar",
        )) {
            val clazz = Class.forName(className)
            assertNotNull(
                "Expected no-arg constructor to be preserved on $className",
                clazz.getDeclaredConstructor(),
            )
        }

        // Verify ML Kit's MlKitInitProvider & Firebase ComponentRegistrar graph initialized cleanly.
        val mlKitContext = MlKitContext.getInstance()
        assertNotNull("Expected MlKitContext instance", mlKitContext)
        assertNotNull("Expected MlKitContext applicationContext", mlKitContext.applicationContext)
    }

    @Test
    fun mainActivityColdStartsWithoutRuntimeExceptions() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("login_grid_selector").assertExists()
            val _ = composeRule.onNodeWithTag("login_name_input").assertExists()
        }
    }
}
