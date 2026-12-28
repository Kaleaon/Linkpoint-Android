package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineBuildStudioObjectEditGuardTest {

    @Test
    fun hasBufferedShapeEditsReturnsFalseForMatchingBaseline() {
        val params = PrimParams()
        assertFalse(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = null,
                baselineSculpt = null,
            ),
        )
    }

    @Test
    fun hasBufferedShapeEditsDetectsParamSculptAndLocalSculptFormChanges() {
        val params = PrimParams()
        assertTrue(
            hasBufferedShapeEdits(
                draftParams = params.copy(profileHollow = 0.25f),
                baselineParams = params,
                draftSculpt = null,
                baselineSculpt = null,
            ),
        )
        val sculptId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sculpt = SculptInfo(assetId = sculptId, type = 1)
        assertTrue(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = sculpt,
                baselineSculpt = null,
            ),
        )
        // Switching into sculpt mode locally before Apply marks shape dirty
        assertTrue(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = null,
                baselineSculpt = null,
                isMeshObject = false,
                isSculptMode = true,
            ),
        )
        // Matching sculpt baseline is clean
        assertFalse(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = sculpt,
                baselineSculpt = sculpt,
                isMeshObject = false,
                isSculptMode = true,
                sculptUuid = sculptId.toString(),
                sculptStitching = BuildStudioShapeLogic.decodeStitchingCode(sculpt),
                sculptMirror = BuildStudioShapeLogic.decodeMirrorFlag(sculpt),
                sculptInvert = BuildStudioShapeLogic.decodeInvertFlag(sculpt),
            ),
        )
        // Changing sculpt mirror flag marks dirty
        assertTrue(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = sculpt,
                baselineSculpt = sculpt,
                isMeshObject = false,
                isSculptMode = true,
                sculptUuid = sculptId.toString(),
                sculptStitching = BuildStudioShapeLogic.decodeStitchingCode(sculpt),
                sculptMirror = true,
                sculptInvert = false,
            ),
        )
        // Mesh objects ignore local sculpt form state
        val meshSculpt = SculptInfo(assetId = sculptId, type = SculptKind.MESH.ordinal)
        assertFalse(
            hasBufferedShapeEdits(
                draftParams = params,
                baselineParams = params,
                draftSculpt = meshSculpt,
                baselineSculpt = meshSculpt,
                isMeshObject = true,
                isSculptMode = true,
            ),
        )
    }

    @Test
    fun hasBufferedLegacyTextureOrMaterialEditsHasNoFalsePositivesAndDetectsChanges() {
        val face = FaceAppearance(
            textureId = UUID.fromString("89556747-24cb-43ed-920b-47caed15465f"),
            repeatU = 1.5f,
            repeatV = 2.0f,
            offsetU = 0.1f,
            offsetV = -0.2f,
            rotation = BuildStudioTextureLogic.degreesToRadians(45f),
            glow = 0.05f,
            fullbright = false,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
            shininess = 0,
            bumpiness = 0,
            color = floatArrayOf(1f, 0.5f, 0.25f, 0.9f),
        )
        val normId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val mat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = normId,
            normTransform = TextureTransform(offsetU = 0.2f, offsetV = 0.3f, scaleU = 2f, scaleV = 3f, rotation = 0f),
            specMap = null,
            specTransform = TextureTransform(),
            specColorR = 0.8f,
            specColorG = 0.7f,
            specColorB = 0.6f,
            specColorA = 1f,
            specExp = 64,
            envIntensity = 32,
        )

        fun check(
            texUuidStr: String = face.textureId.toString(),
            repU: String = LocaleFormatters.formatDecimal(face.repeatU, decimals = 2),
            repV: String = LocaleFormatters.formatDecimal(face.repeatV, decimals = 2),
            rotationDeg: Float = BuildStudioTextureLogic.radiansToNormalizedDegrees(face.rotation),
            texGen: Int = face.texGen,
            shininess: Int = face.shininess,
            glossiness: Int = mat.specExp,
            normMapUuidStr: String = normId.toString(),
        ): Boolean = hasBufferedLegacyTextureOrMaterialEdits(
            baselineFace = face,
            baselineMaterial = mat,
            texUuidStr = texUuidStr,
            repU = repU,
            repV = repV,
            offU = face.offsetU,
            offV = face.offsetV,
            rotationDeg = rotationDeg,
            glow = face.glow,
            fullbright = face.fullbright,
            texGen = texGen,
            shininess = shininess,
            bumpiness = face.bumpiness,
            tintR = face.color[0],
            tintG = face.color[1],
            tintB = face.color[2],
            alpha = face.color[3],
            diffuseAlphaMode = mat.diffuseAlphaMode,
            alphaMaskCutoff = mat.alphaMaskCutoff,
            normMapUuidStr = normMapUuidStr,
            normRepU = LocaleFormatters.formatDecimal(mat.normTransform.scaleU, decimals = 2),
            normRepV = LocaleFormatters.formatDecimal(mat.normTransform.scaleV, decimals = 2),
            normOffU = mat.normTransform.offsetU,
            normOffV = mat.normTransform.offsetV,
            normRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(mat.normTransform.rotation),
            specMapUuidStr = "",
            specRepU = LocaleFormatters.formatDecimal(mat.specTransform.scaleU, decimals = 2),
            specRepV = LocaleFormatters.formatDecimal(mat.specTransform.scaleV, decimals = 2),
            specOffU = mat.specTransform.offsetU,
            specOffV = mat.specTransform.offsetV,
            specRotDeg = BuildStudioTextureLogic.radiansToNormalizedDegrees(mat.specTransform.rotation),
            glossiness = glossiness,
            envIntensity = mat.envIntensity,
            specR = mat.specColorR,
            specG = mat.specColorG,
            specB = mat.specColorB,
        )

        // Exact hydration is clean
        assertFalse(check())
        // Equivalent decimal representation ("1.5" vs "1.50") is clean
        assertFalse(check(repU = "1.5"))
        // Tiny float rounding on rotation is clean
        assertFalse(check(rotationDeg = 45.0005f))
        // Changing repeatU, invalid number, invalid UUID, texGen, shininess, or material fields marks dirty
        assertTrue(check(repU = "2.50"))
        assertTrue(check(repV = "not-a-number"))
        assertTrue(check(texUuidStr = "invalid-uuid"))
        assertTrue(check(texGen = FaceAppearance.TEX_GEN_PLANAR))
        assertTrue(check(shininess = LegacyShininessOption.HIGH.wireValue))
        assertTrue(check(glossiness = 120))
        assertTrue(check(normMapUuidStr = ""))
    }

    @Test
    fun hasBufferedMediaEditsHandlesNullAndPopulatedBaselines() {
        // Null baseline with default values is clean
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
        // Typing a home URL marks dirty
        assertTrue(
            hasBufferedMediaEdits(
                baselineEntry = null,
                homeUrl = "https://example.com",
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
        // Populated baseline matching all fields is clean
        val baseline = MediaEntry(
            homeUrl = "https://example.com/media",
            currentUrl = "https://example.com/media",
            autoPlay = true,
            autoLoop = true,
            autoScale = false,
            autoZoom = true,
            controls = ObjectMedia.CONTROLS_MINI,
            widthPx = 512,
            heightPx = 512,
            firstClickInteract = true,
            whitelistEnable = true,
            whitelist = listOf("*.example.com"),
            permsInteract = ObjectMediaPlayback.PERM_OWNER,
            permsControl = ObjectMediaPlayback.PERM_OWNER,
        )
        assertFalse(
            hasBufferedMediaEdits(
                baselineEntry = baseline,
                homeUrl = baseline.homeUrl,
                widthText = "512",
                heightText = "512",
                autoPlay = true,
                autoLoop = true,
                autoScale = false,
                autoZoom = true,
                firstClickInteract = true,
                controlsStyle = ObjectMedia.CONTROLS_MINI,
                permsInteract = ObjectMediaPlayback.PERM_OWNER,
                permsControl = ObjectMediaPlayback.PERM_OWNER,
                whitelistEnable = true,
                whitelistEntries = listOf("*.example.com"),
                newWhitelistPattern = "",
            ),
        )
        // Unadded whitelist pattern draft or invalid width marks dirty
        assertTrue(
            hasBufferedMediaEdits(
                baselineEntry = baseline,
                homeUrl = baseline.homeUrl,
                widthText = "512",
                heightText = "512",
                autoPlay = true,
                autoLoop = true,
                autoScale = false,
                autoZoom = true,
                firstClickInteract = true,
                controlsStyle = ObjectMedia.CONTROLS_MINI,
                permsInteract = ObjectMediaPlayback.PERM_OWNER,
                permsControl = ObjectMediaPlayback.PERM_OWNER,
                whitelistEnable = true,
                whitelistEntries = listOf("*.example.com"),
                newWhitelistPattern = "*.secondlife.com",
            ),
        )
        assertTrue(
            hasBufferedMediaEdits(
                baselineEntry = baseline,
                homeUrl = baseline.homeUrl,
                widthText = "abc",
                heightText = "512",
                autoPlay = true,
                autoLoop = true,
                autoScale = false,
                autoZoom = true,
                firstClickInteract = true,
                controlsStyle = ObjectMedia.CONTROLS_MINI,
                permsInteract = ObjectMediaPlayback.PERM_OWNER,
                permsControl = ObjectMediaPlayback.PERM_OWNER,
                whitelistEnable = true,
                whitelistEntries = listOf("*.example.com"),
                newWhitelistPattern = "",
            ),
        )
    }
}
