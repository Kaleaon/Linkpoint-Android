package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioEditGuardLogicTest {

    @Test
    fun hasBufferedShapeEditsDetectsParamsAndSculptChanges() {
        val baseParams = PrimParams()
        val baseSculpt = SculptInfo(
            assetId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
            type = 1,
        )

        assertFalse(hasBufferedShapeEdits(baseParams, baseParams, null, null))
        assertFalse(hasBufferedShapeEdits(baseParams, baseParams, baseSculpt, baseSculpt))
        assertTrue(hasBufferedShapeEdits(baseParams.copy(taperX = 0.5f), baseParams, null, null))
        assertTrue(hasBufferedShapeEdits(baseParams, baseParams, baseSculpt, null))
        assertTrue(
            hasBufferedShapeEdits(
                baseParams,
                baseParams,
                baseSculpt.copy(type = 2),
                baseSculpt,
            ),
        )
    }

    @Test
    fun hasBufferedLegacyTextureEditsAvoidsFormattingFalsePositivesAndDetectsRealEdits() {
        val texId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val normId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val specId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val face = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(0.8f, 0.6f, 0.4f, 0.9f),
            repeatU = 1.5f,
            repeatV = 2.0f,
            offsetU = 0.1f,
            offsetV = -0.2f,
            rotation = BuildStudioTextureLogic.degreesToRadians(45f),
            glow = 0.25f,
            fullbright = true,
            texGen = 0,
            shininess = 1,
            bumpiness = 2,
        )
        val material = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normId,
            normTransform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0f),
            specMap = specId,
            specTransform = TextureTransform(offsetU = 0f, offsetV = 0f, scaleU = 1f, scaleV = 1f, rotation = 0f),
            specColorR = 0.5f,
            specColorG = 0.5f,
            specColorB = 0.5f,
            specColorA = 1f,
            specExp = 64,
            envIntensity = 32,
        )

        fun check(
            texUuidStr: String = texId.toString(),
            repU: String = LocaleFormatters.formatDecimal(face.repeatU, decimals = 2),
            repV: String = LocaleFormatters.formatDecimal(face.repeatV, decimals = 2),
            offU: Float = face.offsetU,
            rotationDeg: Float = BuildStudioTextureLogic.radiansToNormalizedDegrees(face.rotation),
            glow: Float = face.glow,
            fullbright: Boolean = face.fullbright,
            diffuseAlphaMode: LegacyAlphaMode = material.diffuseAlphaMode,
            alphaMaskCutoff: Int = material.alphaMaskCutoff,
            normMapUuidStr: String = normId.toString(),
            normRepU: String = LocaleFormatters.formatDecimal(material.normTransform.scaleU, decimals = 2),
            glossiness: Int = material.specExp,
            baselineMaterial: LegacyMaterial? = material,
        ): Boolean = hasBufferedLegacyTextureEdits(
            baselineFace = face,
            baselineMaterial = baselineMaterial,
            texUuidStr = texUuidStr,
            repU = repU,
            repV = repV,
            offU = offU,
            offV = face.offsetV,
            rotationDeg = rotationDeg,
            glow = glow,
            fullbright = fullbright,
            texGen = face.texGen,
            shininess = face.shininess,
            bumpiness = face.bumpiness,
            tintR = face.color[0],
            tintG = face.color[1],
            tintB = face.color[2],
            alpha = face.color[3],
            diffuseAlphaMode = diffuseAlphaMode,
            alphaMaskCutoff = alphaMaskCutoff,
            normMapUuidStr = normMapUuidStr,
            normRepU = normRepU,
            normRepV = LocaleFormatters.formatDecimal(material.normTransform.scaleV, decimals = 2),
            normOffU = material.normTransform.offsetU,
            normOffV = material.normTransform.offsetV,
            normRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(material.normTransform.rotation),
            specMapUuidStr = specId.toString(),
            specRepU = LocaleFormatters.formatDecimal(material.specTransform.scaleU, decimals = 2),
            specRepV = LocaleFormatters.formatDecimal(material.specTransform.scaleV, decimals = 2),
            specOffU = material.specTransform.offsetU,
            specOffV = material.specTransform.offsetV,
            specRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(material.specTransform.rotation),
            glossiness = glossiness,
            envIntensity = material.envIntensity,
            specR = material.specColorR,
            specG = material.specColorG,
            specB = material.specColorB,
        )

        // Exact baseline is clean.
        assertFalse(check())
        // Equivalent decimal formatting and UUID casing/whitespace do not cause false positives.
        assertFalse(check(repV = "2", texUuidStr = "  ${texId.toString().uppercase()}  "))
        assertFalse(check(rotationDeg = 45.001f))
        // Unparseable numbers and invalid UUIDs are dirty.
        assertTrue(check(repU = "not-a-number"))
        assertTrue(check(texUuidStr = "not-a-uuid"))
        assertTrue(check(normMapUuidStr = "bad-uuid"))
        // Real edits to face or legacy material fields are dirty.
        assertTrue(check(repU = "3.00"))
        assertTrue(check(offU = 0.5f))
        assertTrue(check(glow = 0.75f))
        assertTrue(check(fullbright = false))
        assertTrue(check(diffuseAlphaMode = LegacyAlphaMode.EMISSIVE))
        assertTrue(check(alphaMaskCutoff = 200))
        assertTrue(check(normRepU = "4.00"))
        assertTrue(check(glossiness = 100))
    }

    @Test
    fun hasBufferedMediaEditsDetectsFormDraftChangesWithoutFalsePositives() {
        val entry = MediaEntry(
            homeUrl = "https://example.org/home",
            currentUrl = "https://example.org/home",
            autoLoop = false,
            autoPlay = true,
            autoScale = true,
            autoZoom = false,
            controls = ObjectMedia.CONTROLS_STANDARD,
            widthPx = 1024,
            heightPx = 512,
            altImageEnable = false,
            firstClickInteract = false,
            whitelistEnable = true,
            whitelist = listOf("*.example.org"),
            permsInteract = ObjectMediaPlayback.PERM_ALL,
            permsControl = ObjectMediaPlayback.PERM_GROUP,
        )

        fun check(
            baseline: MediaEntry? = entry,
            homeUrl: String = entry.homeUrl,
            widthText: String = entry.widthPx.toString(),
            heightText: String = entry.heightPx.toString(),
            autoPlay: Boolean = entry.autoPlay,
            controlsStyle: Int = entry.controls,
            whitelistEntries: List<String> = entry.whitelist,
            newWhitelistPattern: String = "",
        ): Boolean = hasBufferedMediaEdits(
            baselineEntry = baseline,
            homeUrl = homeUrl,
            widthText = widthText,
            heightText = heightText,
            autoPlay = autoPlay,
            autoLoop = entry.autoLoop,
            autoScale = entry.autoScale,
            autoZoom = entry.autoZoom,
            firstClickInteract = entry.firstClickInteract,
            controlsStyle = controlsStyle,
            permsInteract = entry.permsInteract,
            permsControl = entry.permsControl,
            whitelistEnable = entry.whitelistEnable,
            whitelistEntries = whitelistEntries,
            newWhitelistPattern = newWhitelistPattern,
        )

        assertFalse(check())
        assertFalse(check(widthText = " 1024 "))
        assertTrue(check(homeUrl = "https://example.org/next"))
        assertTrue(check(widthText = "512"))
        assertTrue(check(widthText = "abc"))
        assertTrue(check(autoPlay = false))
        assertTrue(check(controlsStyle = ObjectMedia.CONTROLS_MINI))
        assertTrue(check(whitelistEntries = listOf("*.example.org", "*.secondlife.com")))
        assertTrue(check(newWhitelistPattern = "*.new.org"))

        // Null baseline uses defaults cleanly.
        assertFalse(
            hasBufferedMediaEdits(
                baselineEntry = null,
                homeUrl = "",
                widthText = ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE.toString(),
                heightText = ObjectMediaPlayback.DEFAULT_TEXTURE_SIZE.toString(),
                autoPlay = false,
                autoLoop = false,
                autoScale = true,
                autoZoom = false,
                firstClickInteract = false,
                controlsStyle = ObjectMedia.CONTROLS_STANDARD,
                permsInteract = ObjectMediaPlayback.PERM_ALL,
                permsControl = ObjectMediaPlayback.PERM_ALL,
                whitelistEnable = false,
                whitelistEntries = emptyList(),
                newWhitelistPattern = "",
            ),
        )
    }
}
