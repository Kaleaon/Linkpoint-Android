package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarBodyMesh

/**
 * Resolve the per-primitive `MorphTargetBuffer` vertex offset for an avatar body face.
 *
 * Consolidated avatar body faces (`isConsolidated == true`) already bake each face's base vertex
 * into the shared `IndexBuffer`, so `gl_VertexID` indexes directly into the consolidated
 * `MorphTargetBuffer` at offset `0`. Non-consolidated single-face buffers index from `0` and
 * therefore offset into the shared `MorphTargetBuffer` by `faceVertexOffsets[faceIndex]`.
 */
internal fun resolveAvatarMorphVertexOffset(
    faceIndex: Int,
    isConsolidated: Boolean,
    faceVertexOffsets: IntArray = AvatarBodyMesh.MORPH_TARGETS.faceVertexOffsets,
): Int = if (isConsolidated) 0 else faceVertexOffsets.getOrElse(faceIndex) { 0 }
