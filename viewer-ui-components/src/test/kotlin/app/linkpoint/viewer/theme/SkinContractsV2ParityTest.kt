package app.linkpoint.viewer.theme

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.components.resolveBrutalistControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveEditorialControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveEditorialRadioBorderWidth
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockCornerRadius
import app.linkpoint.viewer.ui.components.resolveSegmentedBlockStrokeWidth
import app.linkpoint.viewer.ui.components.resolveSkinControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveSwissControlBorderWidth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Automated parity test comparing [LookTokenModels], [resolveControlProfile],
 * [resolveChamferCutSize], and [resolveSkinControlBorderWidth] against the vendored
 * `app/src/main/design-tokens/skin-contracts.v2.json` contract.
 */
class SkinContractsV2ParityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun loadSkinContractsV2Root(): JsonObject {
        val candidates = listOf(
            File("src/main/design-tokens/skin-contracts.v2.json"),
            File("app/src/main/design-tokens/skin-contracts.v2.json"),
            File("../app/src/main/design-tokens/skin-contracts.v2.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate skin-contracts.v2.json from ${File(".").absolutePath}")
        return Json.parseToJsonElement(file.readText()).jsonObject
    }

    private fun parseProfile(obj: JsonObject): SkinControlProfile = SkinControlProfile(
        switchStyle = SwitchControlStyle.valueOf(obj.getValue("switchStyle").jsonPrimitive.content),
        checkboxStyle = CheckboxControlStyle.valueOf(obj.getValue("checkboxStyle").jsonPrimitive.content),
        radioStyle = RadioControlStyle.valueOf(obj.getValue("radioStyle").jsonPrimitive.content),
        sliderThumbStyle = SliderThumbStyle.valueOf(obj.getValue("sliderThumbStyle").jsonPrimitive.content),
        sliderTrackStyle = SliderTrackStyle.valueOf(obj.getValue("sliderTrackStyle").jsonPrimitive.content),
        progressStyle = SkinProgressStyle.valueOf(obj.getValue("progressStyle").jsonPrimitive.content),
    )

    @Test
    fun all6ControlStyleEnumsAndChamferModeMatchSkinContractsV2() {
        val root = loadSkinContractsV2Root()
        assertEquals(2, root.getValue("schemaVersion").jsonPrimitive.int)

        val chromeEnums = root.getValue("chromeEnums").jsonObject
        fun parseEnumNames(key: String): Set<String> {
            val array = chromeEnums.getValue(key).jsonArray
            val names = linkedSetOf<String>()
            for (elem in array) {
                val name = elem.jsonObject.getValue("name").jsonPrimitive.content
                assertTrue("Duplicate $key entry '$name' in skin-contracts.v2.json", names.add(name))
            }
            return names
        }

        assertEquals(
            "skin-contracts.v2.json ChamferMode must match Kotlin ChamferMode.entries",
            ChamferMode.entries.map { it.name }.toSet(),
            parseEnumNames("ChamferMode"),
        )
        assertEquals(3, ChamferMode.entries.size)

        val sliderTracks = parseEnumNames("SliderTrackStyle")
        val switches = parseEnumNames("SwitchControlStyle")
        val checkboxes = parseEnumNames("CheckboxControlStyle")
        val radios = parseEnumNames("RadioControlStyle")
        val sliderThumbs = parseEnumNames("SliderThumbStyle")
        val progresses = parseEnumNames("SkinProgressStyle")

        assertEquals(SliderTrackStyle.entries.map { it.name }.toSet(), sliderTracks)
        assertEquals(SwitchControlStyle.entries.map { it.name }.toSet(), switches)
        assertEquals(CheckboxControlStyle.entries.map { it.name }.toSet(), checkboxes)
        assertEquals(RadioControlStyle.entries.map { it.name }.toSet(), radios)
        assertEquals(SliderThumbStyle.entries.map { it.name }.toSet(), sliderThumbs)
        assertEquals(SkinProgressStyle.entries.map { it.name }.toSet(), progresses)

        val totalVariants = sliderTracks.size + switches.size + checkboxes.size +
            radios.size + sliderThumbs.size + progresses.size
        assertEquals("Expected exactly 97 SkinControlProfile variants across 6 axes", 97, totalVariants)
    }

    @Test
    fun all21NavChromeControlProfilesAndChamferModesMatchSkinContractsV2() {
        val root = loadSkinContractsV2Root()
        val navChromeArray = root.getValue("navChrome").jsonArray
        val contractByNavChrome = linkedMapOf<NavChrome, JsonObject>()
        for (elem in navChromeArray) {
            val obj = elem.jsonObject
            val navChrome = NavChrome.valueOf(obj.getValue("name").jsonPrimitive.content)
            assertTrue("Duplicate navChrome '$navChrome' in skin-contracts.v2.json", contractByNavChrome.put(navChrome, obj) == null)
        }
        assertEquals("skin-contracts.v2.json must cover all 21 NavChrome packs", NavChrome.entries.toSet(), contractByNavChrome.keys)
        assertEquals(21, LayoutPacks.ALL.size)

        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL) {
            val entry = contractByNavChrome.getValue(pack.navChrome)
            val expectedProfile = parseProfile(entry.getValue("controlProfile").jsonObject)
            val actualProfile = resolveControlProfile(pack, highContrast = false)
            assertEquals(
                "${pack.key} (${pack.navChrome}) resolveControlProfile must match skin-contracts.v2.json",
                expectedProfile,
                actualProfile,
            )

            val expectedChamfer = ChamferMode.valueOf(entry.getValue("chamferMode").jsonPrimitive.content)
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals(
                "${pack.key} (${pack.navChrome}) chamferMode must match skin-contracts.v2.json",
                expectedChamfer,
                resolved.chamferMode,
            )

            val hcProfileObj = entry["highContrastControlProfile"]?.jsonObject
            if (pack.navChrome == NavChrome.LIQUID_GLASS) {
                assertNotNull("LIQUID_GLASS must declare highContrastControlProfile in skin-contracts.v2.json", hcProfileObj)
                val expectedHcProfile = parseProfile(hcProfileObj!!)
                val actualHcProfile = resolveControlProfile(pack, highContrast = true)
                assertEquals(
                    "LIQUID_GLASS high-contrast frosted downgrade must match skin-contracts.v2.json",
                    expectedHcProfile,
                    actualHcProfile,
                )
            }
        }
    }

    @Test
    fun chamferGeometryAndControlBorderFloorPolicyMatchSkinContractsV2() {
        val root = loadSkinContractsV2Root()
        val chamferGeometry = root.getValue("chamferGeometry").jsonObject
        val cutBounds = chamferGeometry.getValue("cutBoundsDp").jsonObject
        val cyberCuts = cutBounds.getValue("ASYMMETRIC_TWO_CORNER").jsonObject
        val stargateCuts = cutBounds.getValue("SYMMETRIC_FOUR_CORNER").jsonObject

        for (role in ChamferSurfaceRole.entries) {
            assertEquals(
                "Cyberpunk chamfer cut for $role must match skin-contracts.v2.json",
                cyberCuts.getValue(role.name).jsonPrimitive.double.dp,
                resolveChamferCutSize(LayoutPacks.CYBERPUNK, role),
            )
            assertEquals(
                "Stargate chamfer cut for $role must match skin-contracts.v2.json",
                stargateCuts.getValue(role.name).jsonPrimitive.double.dp,
                resolveChamferCutSize(LayoutPacks.STARGATE, role),
            )
        }

        val tickBounds = chamferGeometry.getValue("cornerTickStrokeBoundsDp").jsonObject
        val expectedBaseTick = tickBounds.getValue("baseMinDp").jsonPrimitive.double.dp
        val expectedHcTick = tickBounds.getValue("highContrastMinDp").jsonPrimitive.double.dp

        val palette = Palettes.ALL.first()
        val compactDefault = LookResolver.resolve(
            LayoutPacks.COMPACT,
            buildLinkpointColorScheme(palette, LayoutPacks.COMPACT),
            buildLinkpointExtraColors(palette, LayoutPacks.COMPACT),
            highContrast = false,
        )
        val compactHc = LookResolver.resolve(
            LayoutPacks.COMPACT,
            buildLinkpointColorScheme(palette, LayoutPacks.COMPACT),
            buildLinkpointExtraColors(palette, LayoutPacks.COMPACT),
            highContrast = true,
        )
        assertEquals(expectedBaseTick, compactDefault.cornerTickStrokeWidth(0.5.dp, highContrast = false))
        assertEquals(expectedHcTick, compactHc.cornerTickStrokeWidth(0.5.dp, highContrast = true))

        val borderPolicy = root.getValue("controlBorderFloorPolicy").jsonObject
        val baseFloor = borderPolicy.getValue("baseMinWidthDp").jsonPrimitive.double.dp
        val hcFloor = borderPolicy.getValue("highContrastMinWidthDp").jsonPrimitive.double.dp
        val overrides = borderPolicy.getValue("controlOverrides").jsonObject
        val editorialRadio = overrides.getValue("editorialRadio").jsonObject
        val segmentedBlock = overrides.getValue("segmentedBlock").jsonObject

        assertEquals(baseFloor, resolveSkinControlBorderWidth(compactDefault))
        assertEquals(hcFloor, resolveSkinControlBorderWidth(compactHc))
        assertEquals(baseFloor, resolveBrutalistControlBorderWidth(compactDefault))
        assertEquals(baseFloor, resolveEditorialControlBorderWidth(compactDefault))
        assertEquals(baseFloor, resolveSwissControlBorderWidth(compactDefault))

        assertEquals(
            editorialRadio.getValue("selectedMinWidthDp").jsonPrimitive.double.dp,
            resolveEditorialRadioBorderWidth(compactDefault, selected = true),
        )
        assertEquals(
            editorialRadio.getValue("unselectedMinWidthDp").jsonPrimitive.double.dp,
            resolveEditorialRadioBorderWidth(compactDefault, selected = false),
        )
        assertEquals(
            hcFloor,
            resolveEditorialRadioBorderWidth(compactHc, selected = true),
        )

        val terminalLook = LookResolver.resolve(
            LayoutPacks.TERMINAL,
            buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL),
            buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL),
        )
        val pipBoyLook = LookResolver.resolve(
            LayoutPacks.PIP_BOY,
            buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY),
            buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY),
        )
        assertEquals(
            segmentedBlock.getValue("terminalCornerRadiusDp").jsonPrimitive.double.dp,
            resolveSegmentedBlockCornerRadius(terminalLook),
        )
        assertEquals(
            segmentedBlock.getValue("defaultCornerRadiusDp").jsonPrimitive.double.dp,
            resolveSegmentedBlockCornerRadius(pipBoyLook),
        )
        assertEquals(
            segmentedBlock.getValue("strokeMinWidthDp").jsonPrimitive.double.dp,
            resolveSegmentedBlockStrokeWidth(terminalLook),
        )
    }

    @Test
    fun searchInputPresetContractFieldsAreValid() {
        val root = loadSkinContractsV2Root()
        val preset = root.getValue("searchInputPreset").jsonObject
        assertTrue(preset.getValue("singleLineDefault").jsonPrimitive.boolean)
        assertEquals("search", preset.getValue("submitAction").jsonPrimitive.content)
        assertEquals("search", preset.getValue("resolveUnspecifiedActionTo").jsonPrimitive.content)
        assertTrue(preset.getValue("supportsCustomOnSearch").jsonPrimitive.boolean)
        val defaultSubmit = preset.getValue("defaultSubmitBehavior").jsonObject
        assertTrue(defaultSubmit.getValue("dismissKeyboard").jsonPrimitive.boolean)
        assertTrue(defaultSubmit.getValue("clearFocus").jsonPrimitive.boolean)
        assertTrue(defaultSubmit.getValue("preservesQuery").jsonPrimitive.boolean)
    }
}
