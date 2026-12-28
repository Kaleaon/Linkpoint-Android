package app.linkpoint.core.scene

import kotlin.math.cos
import kotlin.math.sin

private fun sanitizeColladaUvFloat(v: Float): Float = if (v.isFinite()) (if (v == 0f) 0f else v) else 0f

internal fun applyColladaFaceAppearanceUvTransforms(
    faces: List<MeshFace>,
    textures: TextureEntry?,
): List<MeshFace> {
    if (textures == null || faces.isEmpty()) return faces
    var anyChanged = false
    val out = ArrayList<MeshFace>(faces.size)
    val tmpUv = FloatArray(2)
    for (face in faces) {
        val appearance = textures.face(face.faceIndex)
        val repeatU = if (appearance.repeatU.isFinite()) appearance.repeatU else 1f
        val repeatV = if (appearance.repeatV.isFinite()) appearance.repeatV else 1f
        val offsetU = if (appearance.offsetU.isFinite()) appearance.offsetU else 0f
        val offsetV = if (appearance.offsetV.isFinite()) appearance.offsetV else 0f
        val rotation = if (appearance.rotation.isFinite()) appearance.rotation else 0f
        if (repeatU == 1f && repeatV == 1f && offsetU == 0f && offsetV == 0f && rotation == 0f) {
            val _ = out.add(face)
            continue
        }
        val vCount = face.vertexCount
        val transformedUvs = FloatArray(vCount * 2)
        for (v in 0 until vCount) {
            val u = sanitizeColladaUvFloat(face.uvs.getOrElse(v * 2) { 0f })
            val w = sanitizeColladaUvFloat(face.uvs.getOrElse(v * 2 + 1) { 0f })
            PlanarUvProjector.applyTextureEntryTransform(
                u = u,
                v = w,
                repeatU = repeatU,
                repeatV = repeatV,
                offsetU = offsetU,
                offsetV = offsetV,
                rotation = rotation,
                outUv = tmpUv,
            )
            transformedUvs[v * 2] = sanitizeColladaUvFloat(tmpUv[0])
            transformedUvs[v * 2 + 1] = sanitizeColladaUvFloat(tmpUv[1])
        }
        anyChanged = true
        val _ = out.add(
            MeshFace(
                faceIndex = face.faceIndex,
                positions = face.positions,
                normals = face.normals,
                uvs = transformedUvs,
                indices = face.indices,
                skinJoints = face.skinJoints,
                skinWeights = face.skinWeights,
            ),
        )
    }
    return if (anyChanged) out else faces
}

/**
 * Bake the base-color KHR transform after the texture-entry transform, matching
 * materials/include/pbr_lit_helpers.glsl::khrUv. COLLADA has one diffuse UV source.
 */
internal fun applyColladaPbrBaseColorUvTransforms(
    faces: List<MeshFace>,
    pbrFaces: Map<Int, ResolvedPbr>,
): List<MeshFace> {
    if (pbrFaces.isEmpty()) return faces
    return faces.map { face ->
        val pbr = pbrFaces[face.faceIndex] ?: return@map face
        if (TextureSlot.BASE_COLOR !in pbr.textures) return@map face
        val transform = pbr.transforms[TextureSlot.BASE_COLOR] ?: return@map face
        if (transform == TextureTransform()) return@map face
        val scaleU = transform.scaleU.takeIf { it.isFinite() } ?: 1f
        val scaleV = transform.scaleV.takeIf { it.isFinite() } ?: 1f
        val offsetU = transform.offsetU.takeIf { it.isFinite() } ?: 0f
        val offsetV = transform.offsetV.takeIf { it.isFinite() } ?: 0f
        val rotation = transform.rotation.takeIf { it.isFinite() } ?: 0f
        val cs = cos(rotation)
        val sn = sin(rotation)
        val uvs = FloatArray(face.vertexCount * 2)
        for (v in 0 until face.vertexCount) {
            val u = face.uvs[v * 2] * scaleU
            val w = face.uvs[v * 2 + 1] * scaleV
            uvs[v * 2] = sanitizeColladaUvFloat(u * cs + w * sn + offsetU)
            uvs[v * 2 + 1] = sanitizeColladaUvFloat(-u * sn + w * cs + offsetV)
        }
        MeshFace(
            faceIndex = face.faceIndex,
            positions = face.positions,
            normals = face.normals,
            uvs = uvs,
            indices = face.indices,
            skinJoints = face.skinJoints,
            skinWeights = face.skinWeights,
        )
    }
}
