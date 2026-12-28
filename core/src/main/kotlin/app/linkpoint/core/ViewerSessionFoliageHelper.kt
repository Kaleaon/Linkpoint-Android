package app.linkpoint.core

import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Vec3
import kotlin.random.Random

/**
 * Rez a Linden tree (`PCode.TREE`) or grass patch (`PCode.GRASS`) 2 meters ahead of the avatar.
 * When [speciesId] is `null`, a random species is chosen from the matching catalog.
 */
fun ViewerSession.rezFoliage(pcode: Int, speciesId: Int? = null): Boolean = rezFoliageImpl(pcode = pcode, speciesId = speciesId, addFlags = 0L) != null

fun ViewerSession.rezFoliage(pcode: Int, speciesId: Int? = null, addFlags: Long): Vec3? = rezFoliageImpl(pcode = pcode, speciesId = speciesId, addFlags = addFlags)

internal data class ResolvedFoliageRezSpec(
    val wirePcode: Int,
    val speciesId: Int,
    val speciesName: String,
    val scaleX: Float,
    val scaleY: Float,
    val scaleZ: Float,
)

internal fun resolveFoliageRezSpec(
    pcode: Int,
    speciesId: Int?,
    random: Random = Random.Default,
): ResolvedFoliageRezSpec {
    require(PCode.isFoliage(pcode)) { "Expected foliage PCode (TREE/NEW_TREE/GRASS), got $pcode" }
    val isGrass = PCode.isGrass(pcode)
    val wirePcode = if (isGrass) PCode.GRASS else PCode.TREE
    val resolvedId = if (speciesId == null) {
        val keys = if (isGrass) FoliageMeshGenerator.GRASS_SPECIES_CATALOG.keys else FoliageMeshGenerator.TREE_SPECIES_CATALOG.keys
        keys.elementAt(random.nextInt(keys.size))
    } else {
        FoliageMeshGenerator.normalizedSpeciesId(wirePcode, speciesId)
    }
    val speciesName = if (isGrass) {
        FoliageMeshGenerator.grassSpecies(resolvedId).name
    } else {
        FoliageMeshGenerator.treeSpecies(resolvedId).name
    }
    return ResolvedFoliageRezSpec(
        wirePcode = wirePcode,
        speciesId = resolvedId,
        speciesName = speciesName,
        scaleX = if (isGrass) 10.0f else 0.5f,
        scaleY = if (isGrass) 10.0f else 0.5f,
        scaleZ = if (isGrass) 1.5f else 0.5f,
    )
}
