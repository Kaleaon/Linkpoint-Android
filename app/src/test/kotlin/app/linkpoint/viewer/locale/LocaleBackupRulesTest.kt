package app.linkpoint.viewer.locale

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocaleBackupRulesTest {

    private fun resolveAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun parseXml(relativePath: String): Document {
        val file = resolveAppFile(relativePath)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(file).apply {
            documentElement.normalize()
        }
    }

    private fun directChildElements(parent: Element, tagName: String): List<Element> {
        val children = parent.childNodes
        val result = mutableListOf<Element>()
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node is Element && node.tagName == tagName) {
                result += node
            }
        }
        return result
    }

    @Test
    fun androidManifestEnablesSelectiveBackupWithFullBackupAndDataExtractionRules() {
        val doc = parseXml("src/main/AndroidManifest.xml")
        val appElements = doc.getElementsByTagName("application")
        assertEquals(1, appElements.length)
        val app = appElements.item(0) as Element

        val androidNs = "http://schemas.android.com/apk/res/android"
        assertEquals("true", app.getAttributeNS(androidNs, "allowBackup"))
        assertEquals("@xml/full_backup_content", app.getAttributeNS(androidNs, "fullBackupContent"))
        assertEquals("@xml/data_extraction_rules", app.getAttributeNS(androidNs, "dataExtractionRules"))
    }

    @Test
    fun dataExtractionRulesAllowlistOnlyLocalePrefsAndNeverIncludeLinkpoint() {
        val doc = parseXml("src/main/res/xml/data_extraction_rules.xml")
        assertEquals("data-extraction-rules", doc.documentElement.tagName)

        val blocks = listOf("cloud-backup", "device-transfer")
        for (blockName in blocks) {
            val matchingBlocks = directChildElements(doc.documentElement, blockName)
            assertEquals("Expected exactly one <$blockName> block", 1, matchingBlocks.size)
            val block = matchingBlocks.single()

            val includes = directChildElements(block, "include")
            assertEquals("Expected exactly one <include> in <$blockName>", 1, includes.size)
            val include = includes.single()
            assertEquals("sharedpref", include.getAttribute("domain"))
            assertEquals("locale_prefs.xml", include.getAttribute("path"))

            val excludes = directChildElements(block, "exclude")
            val excludedDomainsWithoutPath = excludes
                .filter { it.getAttribute("path").isEmpty() || it.getAttribute("path") == "." }
                .map { it.getAttribute("domain") }
                .toSet()

            assertFalse(
                "<$blockName> must not exclude the entire sharedpref domain when allowlisting locale_prefs.xml",
                "sharedpref" in excludedDomainsWithoutPath,
            )

            // Sensitive domains must never be included and linkpoint.xml must never be included.
            for (inc in includes) {
                val domain = inc.getAttribute("domain")
                val path = inc.getAttribute("path")
                assertFalse("Sensitive domain '$domain' must never be included", domain in setOf("root", "file", "database", "external"))
                assertFalse("linkpoint.xml must never be included", path.contains("linkpoint"))
            }

            assertTrue(
                "<$blockName> should explicitly exclude linkpoint.xml or restrict includes solely to locale_prefs.xml",
                excludes.any { it.getAttribute("domain") == "sharedpref" && it.getAttribute("path") == "linkpoint.xml" } ||
                    includes.all { it.getAttribute("domain") == "sharedpref" && it.getAttribute("path") == "locale_prefs.xml" },
            )
        }
    }

    @Test
    fun fullBackupContentAllowlistsOnlyLocalePrefsAndNeverIncludesLinkpoint() {
        val doc = parseXml("src/main/res/xml/full_backup_content.xml")
        val root = doc.documentElement
        assertNotNull(root)
        assertEquals("full-backup-content", root.tagName)

        val includes = directChildElements(root, "include")
        assertEquals("Expected exactly one <include> in full_backup_content.xml", 1, includes.size)
        val include = includes.single()
        assertEquals("sharedpref", include.getAttribute("domain"))
        assertEquals("locale_prefs.xml", include.getAttribute("path"))

        val excludes = directChildElements(root, "exclude")
        val excludedWholeDomains = excludes
            .filter { it.getAttribute("path").isEmpty() || it.getAttribute("path") == "." }
            .map { it.getAttribute("domain") }
            .toSet()
        assertFalse(
            "full_backup_content.xml must not exclude the entire sharedpref domain when allowlisting locale_prefs.xml",
            "sharedpref" in excludedWholeDomains,
        )

        for (inc in includes) {
            val domain = inc.getAttribute("domain")
            val path = inc.getAttribute("path")
            assertFalse("Sensitive domain '$domain' must never be included", domain in setOf("root", "file", "database", "external"))
            assertFalse("linkpoint.xml must never be included", path.contains("linkpoint"))
        }
    }
}
