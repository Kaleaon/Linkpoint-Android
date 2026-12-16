package app.linkpoint.viewer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.nl.languageid.LanguageIdentification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ReleaseSmokeColdStartInstrumentationTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun coldStartLaunchesApplicationAndMainActivityWithoutCrashing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue("Expected LinkpointApp application instance", context is LinkpointApp)
        val app = context as LinkpointApp
        assertNotNull("AutoBugReporter must be initialized during cold start", app.bugReporter)
        assertNotNull("ViewerHost must be initialized during cold start", app.host)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertEquals(Lifecycle.State.RESUMED, scenario.state)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("login_grid_selector").assertExists()
            val _ = composeRule.onNodeWithTag("login_name_input").assertExists()
        }
    }

    @Test
    fun workManagerInitializesWorkDatabaseImpl() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Verify Room's reflective lookup target for WorkManager (issue #577) survived R8.
        val implClass = Class.forName("androidx.work.impl.WorkDatabase_Impl")
        val noArgCtor = implClass.getDeclaredConstructor()
        assertNotNull("Expected accessible no-arg constructor on WorkDatabase_Impl", noArgCtor)

        // Exercise WorkManager initialization and a lightweight query backed by WorkDatabase_Impl.
        val workManagerClass = Class.forName("androidx.work.WorkManager")
        val getInstance = workManagerClass.getMethod("getInstance", Context::class.java)
        val workManager = getInstance.invoke(null, context)
        assertNotNull("WorkManager.getInstance(context) must return a non-null instance", workManager)

        val getWorkInfosByTag = workManagerClass.getMethod("getWorkInfosByTag", String::class.java)
        val future = getWorkInfosByTag.invoke(workManager, "release-smoke-probe")
        assertNotNull("getWorkInfosByTag must return a ListenableFuture", future)
        val getMethod = future!!.javaClass.getMethod("get", Long::class.javaPrimitiveType, TimeUnit::class.java)
        val infos = getMethod.invoke(future, 10L, TimeUnit.SECONDS) as? List<*>
        assertNotNull("WorkDatabase_Impl query must complete and return a list", infos)
    }

    @Test
    fun mlKitComponentRegistrarsDiscoverAndInstantiateCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val discoveryService = ComponentName(
            context,
            "com.google.mlkit.common.internal.MlKitComponentDiscoveryService",
        )
        val serviceInfo = context.packageManager.getServiceInfo(
            discoveryService,
            PackageManager.GET_META_DATA,
        )
        val metaData = serviceInfo.metaData
        assertNotNull("MlKitComponentDiscoveryService must expose registrar meta-data", metaData)

        val registrarClassNames = metaData!!
            .keySet()
            .filter { key ->
                metaData.getString(key) == "com.google.firebase.components.ComponentRegistrar"
            }
            .map { key -> key.removePrefix("com.google.firebase.components:") }
            .sorted()
        assertTrue(
            "Expected at least one ML Kit ComponentRegistrar declared in manifest meta-data",
            registrarClassNames.isNotEmpty(),
        )

        for (registrarName in registrarClassNames) {
            val registrarClass = Class.forName(registrarName)
            val instance = registrarClass.getDeclaredConstructor().newInstance()
            assertNotNull("Expected $registrarName to instantiate cleanly", instance)
        }

        // Exercise the live ML Kit runtime initialization and client creation path.
        val mlKitContext = MlKitContext.getInstance()
        assertNotNull("MlKitContext must be initialized", mlKitContext)
        val identifier = LanguageIdentification.getClient()
        try {
            assertNotNull("LanguageIdentification.getClient() must return a non-null client", identifier)
        } finally {
            identifier.close()
        }
    }
}
