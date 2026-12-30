package app.linkpoint.viewer.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class LocalePrefsBackupRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var localeManager: LocaleManager

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        localeManager = app.getSystemService(LocaleManager::class.java)
        app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
    }

    @After
    fun tearDown() {
        LocaleRefreshCoordinator.refreshObserverForTest = null
        AppLocaleController.clearPendingConfigRefreshForTest()
    }

    @Test
    fun appLanguageTagPersistsInDedicatedLocalePrefsAndNeverInLinkpointPrefs() {
        val linkpointSp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val localeSp = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)

        val freshPrefs = Prefs(app)
        freshPrefs.appLanguageTag = "ja"

        assertEquals("ja", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, ""))
        assertFalse(
            "linkpoint.xml must not retain app_language_tag",
            linkpointSp.contains(Prefs.KEY_APP_LANGUAGE_TAG),
        )
        assertFalse(
            "linkpoint.xml must not retain legacy app_locale_tags",
            linkpointSp.contains(Prefs.KEY_APP_LOCALE_TAGS),
        )
        assertEquals("ja", Prefs.readAppLanguageTag(app))
        assertEquals("ja", freshPrefs.appLanguageTag)

        // Resetting to System default persists "" in locale_prefs without touching linkpoint.xml
        freshPrefs.appLanguageTag = ""
        assertTrue(localeSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))
        assertEquals("", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, "missing"))
        assertFalse(linkpointSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))
    }

    @Test
    fun firstReadMigratesExistingLocaleTagFromLinkpointToLocalePrefs() {
        val linkpointSp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val localeSp = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)

        // Case 1: canonical app_language_tag in linkpoint.xml migrated via Prefs.readAppLanguageTag
        linkpointSp.edit().clear().putString(Prefs.KEY_APP_LANGUAGE_TAG, "fr-FR").commit()
        localeSp.edit().clear().commit()

        assertEquals("fr", Prefs.readAppLanguageTag(app))
        assertEquals("fr", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, ""))
        assertFalse(linkpointSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))

        // Case 2: legacy app_locale_tags in linkpoint.xml migrated via Prefs(app).appLanguageTag
        linkpointSp.edit().clear().putString(Prefs.KEY_APP_LOCALE_TAGS, "de-DE,en-US").commit()
        localeSp.edit().clear().commit()

        val migratedPrefs = Prefs(app)
        assertEquals("de", migratedPrefs.appLanguageTag)
        assertEquals("de", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, ""))
        assertFalse(linkpointSp.contains(Prefs.KEY_APP_LOCALE_TAGS))
    }

    @Test
    fun restoredLocalePrefsWithEmptyLinkpointMigratesTagToLocaleManagerOnFirstLaunch() {
        val linkpointSp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val localeSp = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)

        // Simulate Android Auto Backup / Device Transfer restore:
        // only locale_prefs.xml is restored; linkpoint.xml and LocaleManager are empty.
        linkpointSp.edit().clear().commit()
        localeSp.edit().clear().putString(Prefs.KEY_APP_LANGUAGE_TAG, "es").commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()

        val restoredPrefs = Prefs(app)
        val initialTag = AppLocaleController.readInitialTag(app, restoredPrefs)

        assertEquals("es", initialTag)
        assertEquals("es", localeManager.applicationLocales.toLanguageTags())
        assertEquals("es", localeSp.getString(Prefs.KEY_APP_LANGUAGE_TAG, ""))
        assertTrue(restoredPrefs.appLocaleMigratedToPlatform)
        assertFalse(linkpointSp.contains(Prefs.KEY_APP_LANGUAGE_TAG))
    }

    @Test
    fun restoredLocalePrefsTriggersDeferredRefreshOnFirstLaunchConfigChangeWithoutHostInit() {
        val linkpointSp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val localeSp = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)

        // Simulate Android Auto Backup / Device Transfer restore with non-default language "es":
        // only locale_prefs.xml is restored; linkpoint.xml and LocaleManager are empty.
        linkpointSp.edit().clear().commit()
        localeSp.edit().clear().putString(Prefs.KEY_APP_LANGUAGE_TAG, "es").commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()

        val observedRefreshLocales = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedRefreshLocales.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        app.onCreate()
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Restore startup migration must not initialize ViewerHost", app.hostOrNull)
        assertEquals("es", localeManager.applicationLocales.toLanguageTags())
        assertTrue(Prefs(app).appLocaleMigratedToPlatform)
        assertTrue(
            "Restore migration to a different locale must defer refresh until onConfigurationChanged",
            observedRefreshLocales.isEmpty(),
        )

        val esConfig = Configuration(app.resources.configuration).apply {
            setLocales(LocaleList.forLanguageTags("es"))
        }
        app.onConfigurationChanged(esConfig)
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Deferred restore refresh must not initialize ViewerHost", app.hostOrNull)
        assertEquals(1, observedRefreshLocales.size)
        assertTrue(
            "Expected restore refresh context to carry Spanish locale, got ${observedRefreshLocales.single()}",
            observedRefreshLocales.single().startsWith("es"),
        )
    }

    @Test
    fun restoredLocalePrefsMatchingDeviceLocaleTriggersImmediateTargetContextRefresh() {
        val linkpointSp = app.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE)
        val localeSp = app.getSharedPreferences(Prefs.LOCALE_PREFS_NAME, Context.MODE_PRIVATE)

        // Simulate restore where saved language ("en") matches the device's current configuration locale.
        linkpointSp.edit().clear().commit()
        localeSp.edit().clear().putString(Prefs.KEY_APP_LANGUAGE_TAG, "en").commit()
        localeManager.applicationLocales = LocaleList.getEmptyLocaleList()

        val observedRefreshLocales = CopyOnWriteArrayList<String>()
        LocaleRefreshCoordinator.refreshObserverForTest = { ctx ->
            val _ = observedRefreshLocales.add(ctx.resources.configuration.locales.toLanguageTags())
        }

        assertNull("ViewerHost must start uninitialized", app.hostOrNull)

        app.onCreate()
        runBlocking { app.awaitPendingLocaleRefreshForTesting() }

        assertNull("Immediate restore refresh must not initialize ViewerHost", app.hostOrNull)
        assertEquals("en", localeManager.applicationLocales.toLanguageTags())
        assertTrue(Prefs(app).appLocaleMigratedToPlatform)
        assertEquals(1, observedRefreshLocales.size)
        assertTrue(
            "Expected immediate restore refresh context to carry English locale, got ${observedRefreshLocales.single()}",
            observedRefreshLocales.single().startsWith("en"),
        )
    }
}
