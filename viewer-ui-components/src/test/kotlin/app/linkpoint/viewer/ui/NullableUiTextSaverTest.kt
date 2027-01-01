package app.linkpoint.viewer.ui

import android.os.Parcelable
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.SaverScope
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.Serializable

class NullableUiTextSaverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val bundleSafePredicate: (Any) -> Boolean = { value -> isAndroidBundleSafe(value) }
    private val saverScope = SaverScope(bundleSafePredicate)

    @Test
    fun roundTripsNullThroughSaveableStateRegistry() {
        val restored = roundTripThroughRegistry(null)
        assertNull(restored)
    }

    @Test
    fun roundTripsDynamicStringThroughSaveableStateRegistry() {
        val original = UiText.DynamicString("Server rejected teleport: region offline")
        val restored = roundTripThroughRegistry(original)
        assertEquals(original, restored)
    }

    @Test
    fun roundTripsStringResourceWithAllSupportedPrimitiveArgs() {
        val original = UiText.StringResource(
            resId = 0x7f100001,
            args = listOf(
                "Ahern",
                128,
                9_000_000_000L,
                1.5f,
                2.75,
                true,
                7.toByte(),
                42.toShort(),
                'Z',
            ),
        )
        val restored = roundTripThroughRegistry(original)
        assertEquals(original, restored)
    }

    @Test
    fun roundTripsPluralResourceWithNestedUiTextArgs() {
        val nestedReason = UiText.StringResource(
            resId = 0x7f100002,
            args = listOf(UiText.DynamicString("codec_timeout")),
        )
        val original = UiText.PluralResource(
            resId = 0x7f0f0003,
            quantity = 3,
            args = listOf(3, nestedReason),
        )
        val restored = roundTripThroughRegistry(original)
        assertEquals(original, restored)
    }

    @Test
    fun fallsBackUnsupportedArgToStringSafely() {
        class CustomArg(val label: String) {
            override fun toString(): String = "Custom($label)"
        }

        val original = UiText.StringResource(
            resId = 0x7f100004,
            args = listOf(CustomArg("alpha")),
        )
        val restored = roundTripThroughRegistry(original)
        assertEquals(
            UiText.StringResource(resId = 0x7f100004, args = listOf("Custom(alpha)")),
            restored,
        )
    }

    @Test
    fun malformedPayloadsRestoreToNullWithoutThrowing() {
        assertNull(NullableUiTextSaver.restore("not-a-list"))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("unknown_tag")))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("s")))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("s", "not-an-int")))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("p", 123)))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("p", 123, "not-an-int")))
        assertNull(NullableUiTextSaver.restore(arrayListOf<Any>("d")))
    }

    private fun roundTripThroughRegistry(value: UiText?): UiText? {
        val encoded = with(NullableUiTextSaver) { saverScope.save(value) }
        assertNotNull("Encoded payload must be non-null so SaveableStateRegistry persists it", encoded)
        assertTrue(
            "Encoded payload must contain only Android Bundle-safe primitives and lists",
            bundleSafePredicate(encoded!!),
        )

        val saveRegistry = SaveableStateRegistry(restoredValues = null, canBeSaved = bundleSafePredicate)
        val entry = saveRegistry.registerProvider("ui_text") { encoded }
        val savedMap = saveRegistry.performSave()
        entry.unregister()

        val restoreRegistry = SaveableStateRegistry(restoredValues = savedMap, canBeSaved = bundleSafePredicate)
        val restoredPayload = restoreRegistry.consumeRestored("ui_text")
        assertNotNull(restoredPayload)
        return NullableUiTextSaver.restore(restoredPayload!!)
    }

    private fun isAndroidBundleSafe(value: Any?): Boolean = when (value) {
        null,
        is String,
        is Int,
        is Long,
        is Float,
        is Double,
        is Boolean,
        is Byte,
        is Short,
        is Char,
        is Parcelable,
        -> true

        is ArrayList<*> -> value.all { isAndroidBundleSafe(it) }

        is Serializable -> value !is List<*>

        else -> false
    }
}
