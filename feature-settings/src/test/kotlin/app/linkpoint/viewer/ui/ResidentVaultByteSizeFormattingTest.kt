package app.linkpoint.viewer.ui

import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.Locale

class ResidentVaultByteSizeFormattingTest {

    @get:Rule
    val testTimeout: Timeout = Timeout.seconds(15)

    @Test
    fun formatVaultByteSizeRespectsLocaleAndLocalizedTemplates() {
        val arLocale = Locale.forLanguageTag("ar")

        assertEquals("0 B", formatVaultByteSize(-5L, locale = Locale.US))
        assertEquals("512 B", formatVaultByteSize(512L, locale = Locale.US))
        assertEquals("1.5 KB", formatVaultByteSize(1536L, locale = Locale.US))
        assertEquals("1.5 MB", formatVaultByteSize(1536L * 1024L, locale = Locale.US))

        assertEquals("512 B", formatVaultByteSize(512L, locale = Locale.GERMANY))
        assertEquals("1,5 KB", formatVaultByteSize(1536L, locale = Locale.GERMANY))
        assertEquals("1,5 MB", formatVaultByteSize(1536L * 1024L, locale = Locale.GERMANY))

        assertEquals(
            LocaleFormatters.formatByteSize(
                bytes = 512L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                megabytesDecimals = 1,
                locale = arLocale,
            ),
            formatVaultByteSize(
                bytes = 512L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                locale = arLocale,
            ),
        )
        assertEquals(
            LocaleFormatters.formatByteSize(
                bytes = 1536L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                megabytesDecimals = 1,
                locale = arLocale,
            ),
            formatVaultByteSize(
                bytes = 1536L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                locale = arLocale,
            ),
        )
        assertEquals(
            LocaleFormatters.formatByteSize(
                bytes = 1536L * 1024L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                megabytesDecimals = 1,
                locale = arLocale,
            ),
            formatVaultByteSize(
                bytes = 1536L * 1024L,
                bytesTemplate = "%1\$s بايت",
                kilobytesTemplate = "%1\$s ك.ب",
                megabytesTemplate = "%1\$s م.ب",
                locale = arLocale,
            ),
        )
    }
}
